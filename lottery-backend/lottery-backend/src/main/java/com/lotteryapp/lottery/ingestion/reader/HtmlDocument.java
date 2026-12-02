package com.lotteryapp.lottery.ingestion.reader;

import java.io.IOException;
import java.util.*;
import java.util.function.Predicate;

public final class HtmlDocument {
    private final Node root = new Node("document", Map.of(), null);
    private boolean truncated;

    public static final class Node {
        public final String tag;
        public final Map<String, String> attributes;
        public final Node parent;
        public final List<Node> children = new ArrayList<>();
        private String content;
        private String cachedText;

        private Node(String tag, Map<String, String> attributes, Node parent) {
            this.tag = tag;
            this.attributes = attributes;
            this.parent = parent;
        }

        public String attr(String name) { return attributes.getOrDefault(name, ""); }
        public boolean hasClass(String name) { return Arrays.asList(attr("class").split("\\s+")).contains(name); }
        public String text() {
            if (cachedText == null) {
                if (tag.equals("script") || tag.equals("style")) return "";
                StringBuilder value = new StringBuilder(content == null ? "" : content);
                for (Node child : children) value.append(' ').append(child.text());
                cachedText = value.toString().replace('\u00a0', ' ').replaceAll("\\s+", " ").trim();
            }
            return cachedText;
        }

        public List<Node> find(Predicate<Node> predicate) {
            List<Node> result = new ArrayList<>();
            Deque<Node> work = new ArrayDeque<>();
            work.push(this);
            while (!work.isEmpty()) {
                Node node = work.pop();
                if (predicate.test(node)) result.add(node);
                for (int i = node.children.size() - 1; i >= 0; i--) work.push(node.children.get(i));
            }
            return result;
        }
        public List<Node> tags(String name) { return find(node -> node.tag.equals(name)); }
    }

    public Node root() { return root; }
    public boolean truncated() { return truncated; }

    private static final java.util.regex.Pattern TOKENS = java.util.regex.Pattern.compile(
            "(?s)<!--.*?-->|<![^>]*>|<(/?)([A-Za-z][A-Za-z0-9:-]*)((?:[^>\"']|\"[^\"]*\"|'[^']*')*)>|([^<]+)");
    private static final java.util.regex.Pattern ATTRIBUTES = java.util.regex.Pattern.compile(
            "([A-Za-z_:][-A-Za-z0-9_:.]*)(?:\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s\"'=<>]+)))?");
    private static final Set<String> VOID = Set.of("area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta", "param", "source", "track", "wbr");
    private static final java.util.regex.Pattern ENTITIES = java.util.regex.Pattern.compile("&(#x[0-9a-fA-F]+|#[0-9]+|[A-Za-z]+);");
    private static final Map<String, String> NAMED_ENTITIES = Map.ofEntries(Map.entry("amp", "&"), Map.entry("lt", "<"), Map.entry("gt", ">"),
            Map.entry("quot", "\""), Map.entry("apos", "'"), Map.entry("nbsp", " "), Map.entry("reg", "®"),
            Map.entry("trade", "™"), Map.entry("ndash", "–"), Map.entry("mdash", "—"), Map.entry("bull", "•"));

    public static HtmlDocument read(String markup) throws IOException {
        HtmlDocument document = new HtmlDocument();
        Deque<Node> stack = new ArrayDeque<>(); stack.push(document.root);
        java.util.regex.Matcher tokens = TOKENS.matcher(markup);
        int count = 0;
        while (tokens.find()) {
            String tag = tokens.group(2);
            if (tag == null) {
                if (tokens.group(4) != null) {
                    Node node = new Node("#text", Map.of(), stack.peek());
                    node.content = decode(tokens.group(4)); stack.peek().children.add(node);
                    if (++count > 150_000) { document.truncated = true; return document; }
                }
                continue;
            }
            tag = tag.toLowerCase(Locale.ROOT);
            boolean closing = "/".equals(tokens.group(1));
            if (closing) {
                String name = tag;
                if (stack.stream().anyMatch(node -> node.tag.equals(name)))
                    while (stack.size() > 1) if (stack.pop().tag.equals(name)) break;
                continue;
            }
            if ((tag.equals("td") || tag.equals("th")) && (stack.peek().tag.equals("td") || stack.peek().tag.equals("th"))) stack.pop();
            if ((tag.equals("li") || tag.equals("tr") || tag.equals("p")) && stack.peek().tag.equals(tag)) stack.pop();
            Map<String, String> attributes = new HashMap<>();
            java.util.regex.Matcher values = ATTRIBUTES.matcher(tokens.group(3));
            while (values.find()) {
                String value = values.group(2) != null ? values.group(2) : values.group(3) != null ? values.group(3) : values.group(4);
                attributes.put(values.group(1).toLowerCase(Locale.ROOT), decode(value == null ? "" : value));
            }
            Node node = new Node(tag, attributes, stack.peek()); stack.peek().children.add(node);
            if (++count > 150_000) { document.truncated = true; return document; }
            if (tag.equals("script") || tag.equals("style")) {
                java.util.regex.Matcher end = java.util.regex.Pattern.compile("(?i)</" + tag + "\\s*>").matcher(markup);
                if (!end.find(tokens.end())) break;
                tokens.region(end.end(), markup.length());
                continue;
            }
            if (!VOID.contains(tag) && !tokens.group(3).trim().endsWith("/")) stack.push(node);
            if (stack.size() > 120) { document.truncated = true; return document; }
        }
        return document;
    }

    private static String decode(String value) {
        if (value.indexOf('&') < 0) return value;
        java.util.regex.Matcher matches = ENTITIES.matcher(value);
        StringBuilder result = new StringBuilder();
        while (matches.find()) {
            String key = matches.group(1), replacement = NAMED_ENTITIES.get(key);
            if (key.startsWith("#")) try {
                int number = key.startsWith("#x") ? Integer.parseInt(key.substring(2), 16) : Integer.parseInt(key.substring(1));
                if (Character.isValidCodePoint(number)) replacement = new String(Character.toChars(number));
            } catch (IllegalArgumentException ignored) { }
            matches.appendReplacement(result, java.util.regex.Matcher.quoteReplacement(replacement == null ? matches.group() : replacement));
        }
        matches.appendTail(result); return result.toString();
    }
}
