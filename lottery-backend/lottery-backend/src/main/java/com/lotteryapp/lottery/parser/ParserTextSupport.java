package com.lotteryapp.lottery.parser;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class ParserTextSupport {

    private ParserTextSupport() {}

    // ----------- Text normalization -----------

    static String stripHtml(String html) {
        if (html == null) return "";
        String x = html.replace('\u00A0', ' ');
        x = x.replaceAll("(?is)<script.*?</script>", " ");
        x = x.replaceAll("(?is)<style.*?</style>", " ");
        x = x.replaceAll("<[^>]+>", " ");
        x = x.replaceAll("[\\r\\n\\t]+", " ");
        x = x.replaceAll("\\s{2,}", " ").trim();
        return x;
    }

    // ----------- Dates -----------

    private static final Pattern DATE_ISO = Pattern.compile("\\b\\d{4}-\\d{2}-\\d{2}\\b");
    private static final Pattern DATE_MDY = Pattern.compile("\\b\\d{1,2}[/-]\\d{1,2}[/-]\\d{4}\\b");
    private static final Pattern DATE_MONTH_NAME = Pattern.compile(
            "\\b(?:Jan(?:uary)?|Feb(?:ruary)?|Mar(?:ch)?|Apr(?:il)?|May|Jun(?:e)?|Jul(?:y)?|Aug(?:ust)?|" +
                    "Sep(?:t)?(?:ember)?|Oct(?:ober)?|Nov(?:ember)?|Dec(?:ember)?)\\s+\\d{1,2},\\s*\\d{4}\\b",
            Pattern.CASE_INSENSITIVE
    );

    private static final List<DateTimeFormatter> DATE_FORMATS = List.of(
            DateTimeFormatter.ISO_LOCAL_DATE,
            DateTimeFormatter.ofPattern("M/d/uuuu", Locale.ENGLISH),
            DateTimeFormatter.ofPattern("MM/dd/uuuu", Locale.ENGLISH),
            DateTimeFormatter.ofPattern("M-d-uuuu", Locale.ENGLISH),
            DateTimeFormatter.ofPattern("MM-d-uuuu", Locale.ENGLISH),
            DateTimeFormatter.ofPattern("MMM d, uuuu", Locale.ENGLISH),
            DateTimeFormatter.ofPattern("MMM dd, uuuu", Locale.ENGLISH),
            DateTimeFormatter.ofPattern("MMMM d, uuuu", Locale.ENGLISH),
            DateTimeFormatter.ofPattern("MMMM dd, uuuu", Locale.ENGLISH)
    );

    static LocalDate parseFlexibleDate(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        if (s.isBlank()) return null;

        // If it's an ISO date-time, peel the date head.
        int t = s.indexOf('T');
        if (t > 0 && s.length() >= 10) {
            LocalDate head = parseFlexibleDate(s.substring(0, 10));
            if (head != null) return head;
        }

        for (DateTimeFormatter f : DATE_FORMATS) {
            try {
                return LocalDate.parse(s, f);
            } catch (DateTimeParseException ignore) {
            }
        }
        return null;
    }

    static List<DateMatch> findAllDates(String text) {
        List<DateMatch> out = new ArrayList<>();
        if (text == null || text.isBlank()) return out;

        addDateMatches(out, DATE_ISO, text);
        addDateMatches(out, DATE_MDY, text);
        addDateMatches(out, DATE_MONTH_NAME, text);

        // keep in document order
        out.sort((a, b) -> Integer.compare(a.startIndex(), b.startIndex()));
        return out;
    }

    private static void addDateMatches(List<DateMatch> out, Pattern p, String text) {
        Matcher m = p.matcher(text);
        while (m.find()) {
            String raw = m.group(0);
            LocalDate d = parseFlexibleDate(raw);
            if (d != null) {
                out.add(new DateMatch(d, raw, m.start(), m.end()));
            }
        }
    }

    record DateMatch(LocalDate date, String raw, int startIndex, int endIndex) {}

    // ----------- Numbers -----------

    private static final Pattern INT_1_2 = Pattern.compile("\\b\\d{1,2}\\b");

    static List<Integer> extractInts1to99(String text) {
        List<Integer> out = new ArrayList<>();
        if (text == null || text.isBlank()) return out;
        Matcher m = INT_1_2.matcher(text);
        while (m.find()) {
            try {
                int v = Integer.parseInt(m.group(0));
                if (v >= 1 && v <= 99) out.add(v);
            } catch (Exception ignore) {
            }
        }
        return out;
    }

    // ----------- Money -----------

    static final Pattern MONEY = Pattern.compile("\\$?\\s*([0-9]{1,3}(?:,[0-9]{3})+|[0-9]+)");

    static Long parseMoneyFirst(String text) {
        if (text == null || text.isBlank()) return null;
        Matcher m = MONEY.matcher(text);
        if (!m.find()) return null;
        try {
            return Long.parseLong(m.group(1).replace(",", ""));
        } catch (Exception ignore) {
            return null;
        }
    }

    // ----------- Time / TZ -----------

    private static final Pattern TIME_12H = Pattern.compile("\\b(1[0-2]|0?[1-9]):([0-5]\\d)\\s*(AM|PM)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern TIME_24H = Pattern.compile("\\b([01]?\\d|2[0-3]):([0-5]\\d)\\b");

    private static final Pattern IANA_TZ = Pattern.compile("\\b[A-Za-z]+/[A-Za-z_]+\\b");
    private static final Pattern TZ_ABBR = Pattern.compile("\\b(ET|EST|EDT|CT|CST|CDT|MT|MST|MDT|PT|PST|PDT)\\b");

    static LocalTime parseTimeFirst(String text) {
        if (text == null || text.isBlank()) return null;

        // ISO HH:mm[:ss]
        String t = text.trim();
        try {
            if (t.length() >= 5 && t.charAt(2) == ':') {
                return LocalTime.parse(t.length() > 8 ? t.substring(0, 8) : t);
            }
        } catch (Exception ignore) {
        }

        Matcher m12 = TIME_12H.matcher(text);
        if (m12.find()) {
            int hh = Integer.parseInt(m12.group(1));
            int mm = Integer.parseInt(m12.group(2));
            String ap = m12.group(3).toUpperCase(Locale.ROOT);
            if ("PM".equals(ap) && hh != 12) hh += 12;
            if ("AM".equals(ap) && hh == 12) hh = 0;
            return LocalTime.of(hh, mm);
        }

        Matcher m24 = TIME_24H.matcher(text);
        if (m24.find()) {
            int hh = Integer.parseInt(m24.group(1));
            int mm = Integer.parseInt(m24.group(2));
            return LocalTime.of(hh, mm);
        }

        return null;
    }

    static String parseTimeZoneIdFirst(String text) {
        if (text == null || text.isBlank()) return null;

        Matcher mi = IANA_TZ.matcher(text);
        while (mi.find()) {
            String candidate = mi.group(0);
            if (ZoneId.getAvailableZoneIds().contains(candidate)) return candidate;
        }

        Matcher ma = TZ_ABBR.matcher(text.toUpperCase(Locale.ROOT));
        if (ma.find()) {
            return switch (ma.group(1)) {
                case "ET", "EST", "EDT" -> "America/New_York";
                case "CT", "CST", "CDT" -> "America/Chicago";
                case "MT", "MST", "MDT" -> "America/Denver";
                case "PT", "PST", "PDT" -> "America/Los_Angeles";
                default -> null;
            };
        }

        return null;
    }
}
