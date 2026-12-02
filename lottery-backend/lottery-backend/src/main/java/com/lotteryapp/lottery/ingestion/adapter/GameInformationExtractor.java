package com.lotteryapp.lottery.ingestion.adapter;

import com.lotteryapp.lottery.ingestion.model.*;
import java.time.*;
import java.util.*;
import java.util.regex.*;

public final class GameInformationExtractor {
    private GameInformationExtractor() {}
    private static final String COUNT = "(one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|[0-9]+)";
    private static final Pattern CHOOSE = Pattern.compile("(?i)(?:select|choose|pick)\\s+" + COUNT
            + "(?:\\s*\\(\\d+\\))?\\s+(?:different\\s+)?(?:white\\s+)?(?:single[- ]digit\\s+)?numbers?\\s+(?:from|between)\\s+(\\d+)\\s+(?:through|to|and|-)\\s+(\\d+)");
    private static final Pattern DRAWN = Pattern.compile("(?i)" + COUNT
            + "\\s+(white\\s+balls?|(?:gold|red)\\s+(?:mega\\s+ball|powerball)|(?:mega\\s+ball|powerball))"
            + "[^.;]{0,100}?(?:numbered|from|between)\\s+(\\d+)\\s+(?:through|to|and|-)\\s+(\\d+)");
    private static final Pattern BONUS = Pattern.compile("(?i)(?:select|choose|pick)\\s+(?:one|1)\\s+"
            + "(?:additional\\s+)?(?:(?:red|gold)\\s+)?(?:number|powerball|mega\\s+ball|bonus\\s+ball)"
            + "[^.;]{0,60}?(?:from|between)\\s+(\\d+)\\s+(?:through|to|and|-)\\s+(\\d+)");

    public static IngestedRules rules(String text) {
        IngestedRules rules = new IngestedRules();
        Matcher main = CHOOSE.matcher(text);
        if (main.find()) {
            rules.setWhitePickCount(count(main.group(1)));
            rules.setWhiteMin(ExtractedValues.integer(main.group(2))); rules.setWhiteMax(ExtractedValues.integer(main.group(3)));
        }
        Matcher drawn = DRAWN.matcher(text);
        while (drawn.find()) {
            if (drawn.group(2).toLowerCase(Locale.ROOT).startsWith("white")) {
                rules.setWhitePickCount(count(drawn.group(1))); rules.setWhiteMin(ExtractedValues.integer(drawn.group(3)));
                rules.setWhiteMax(ExtractedValues.integer(drawn.group(4)));
            } else {
                rules.setRedPickCount(count(drawn.group(1))); rules.setRedMin(ExtractedValues.integer(drawn.group(3)));
                rules.setRedMax(ExtractedValues.integer(drawn.group(4)));
            }
        }
        Matcher bonus = BONUS.matcher(text);
        while (bonus.find()) {
            String following = text.substring(bonus.start(), Math.min(text.length(), bonus.end() + 65)).toLowerCase(Locale.ROOT);
            if (!following.contains("powerball") && !following.contains("mega ball") && !following.contains("bonus")) continue;
            rules.setRedPickCount(1); rules.setRedMin(ExtractedValues.integer(bonus.group(1))); rules.setRedMax(ExtractedValues.integer(bonus.group(2)));
        }
        String lower = text.toLowerCase(Locale.ROOT);
        if (lower.contains("in any order") || lower.contains("order does not matter")) rules.setWhiteOrdered(false);
        if (lower.contains("in exact order") || lower.contains("in the exact order")) rules.setWhiteOrdered(true);
        if (lower.contains("numbers may be repeated") || lower.contains("digits may be repeated")) rules.setWhiteAllowRepeats(true);
        if (lower.contains("numbers cannot be repeated") || lower.contains("no number may be repeated")) rules.setWhiteAllowRepeats(false);
        Matcher effective = Pattern.compile("(?i)(?:format|matrix|rules|changes?)\\s+(?:are\\s+)?effective\\s+([^.;]{1,55})").matcher(text);
        if (effective.find()) rules.setFormatStartDate(ExtractedValues.date(effective.group(1)));
        // A date by itself is not confirmation of a newly announced number format.
        if (rules.getWhitePickCount() == null && rules.getRedPickCount() == null && rules.getWhiteOrdered() == null
                && rules.getWhiteAllowRepeats() == null && rules.getFormatStartDate() == null) return null;
        return rules;
    }

    public static IngestedSchedule schedule(String text) {
        String normalized = text.replaceAll("(?i)([ap])\\s*\\.\\s*m\\s*\\.", "$1m");
        Matcher sentence = Pattern.compile("(?i)(?:drawings?\\s+(?:are\\s+)?(?:held|occur|take place)|draws?\\s+(?:are\\s+)?held)[^.!?]{0,230}").matcher(normalized);
        StringBuilder relevant = new StringBuilder();
        while (sentence.find()) relevant.append(' ').append(sentence.group());
        String value = relevant.toString();
        if (value.isBlank()) return null;
        Set<String> days = new LinkedHashSet<>();
        for (DayOfWeek day : DayOfWeek.values())
            if (Pattern.compile("\\b" + day + "\\b").matcher(value.toUpperCase(Locale.ROOT)).find()) days.add(day.name());
        Matcher range = Pattern.compile("(?i)(Monday|Tuesday|Wednesday|Thursday|Friday|Saturday|Sunday)\\s+(?:through|to|-)\\s+(Monday|Tuesday|Wednesday|Thursday|Friday|Saturday|Sunday)").matcher(value);
        if (range.find()) {
            int day = DayOfWeek.valueOf(range.group(1).toUpperCase(Locale.ROOT)).getValue();
            int end = DayOfWeek.valueOf(range.group(2).toUpperCase(Locale.ROOT)).getValue();
            for (int n = 0; n < 7; n++, day = day % 7 + 1) { days.add(DayOfWeek.of(day).name()); if (day == end) break; }
        }
        Matcher times = Pattern.compile("(?i)\\b\\d{1,2}(?::\\d{2})?\\s*(?:AM|PM)\\b").matcher(value);
        Set<String> uniqueTimes = new HashSet<>();
        while (times.find()) uniqueTimes.add(times.group().toUpperCase(Locale.ROOT));
        return IngestedSchedule.builder().drawDays(new ArrayList<>(days)).drawTimeLocal(uniqueTimes.size() > 1 ? null : ExtractedValues.time(value))
                .drawTimeZoneId(ExtractedValues.zone(value)).build();
    }

    public static void metadata(String text, ExtractionResult result) {
        Matcher next = Pattern.compile("(?i)next\\s+draw(?:ing)?(?:\\s+date)?\\s*:?\\s*(.{0,90})").matcher(text);
        if (next.find()) put(result, "nextDrawDate", ExtractedValues.date(next.group(1)));
        Matcher jackpot = Pattern.compile("(?i)(?:estimated|est\\.)?\\s*(?:annuitized\\s+)?jackpot[^$]{0,65}(\\$[\\d,.]+\\s*(?:million|billion|[mb])?)").matcher(text);
        if (jackpot.find()) put(result, "jackpotAmount", ExtractedValues.money(jackpot.group(1)));
        Matcher cash = Pattern.compile("(?i)cash\\s+(?:value|option)[^$]{0,40}(\\$[\\d,.]+\\s*(?:million|billion|[mb])?)").matcher(text);
        if (cash.find()) put(result, "cashValue", ExtractedValues.money(cash.group(1)));
        IngestedSchedule schedule = schedule(text);
        if (schedule != null) {
            put(result, "drawTimeLocal", schedule.getDrawTimeLocal()); put(result, "drawTimeZoneId", schedule.getDrawTimeZoneId());
        }
    }
    public static void drawMetadata(String text, IngestedDraw draw) {
        ExtractionResult details = new ExtractionResult();
        metadata(text, details);
        draw.setJackpotAmount((Long) details.getMetadata().get("jackpotAmount"));
        draw.setCashValue((Long) details.getMetadata().get("cashValue"));
        Matcher multiplier = Pattern.compile("(?i)(?:Power\\s*Play|Megaplier|Multiplier)\\s*[:x×]?\\s*(\\d{1,2})\\s*[x×]?").matcher(text);
        if (multiplier.find()) draw.setMultiplier(ExtractedValues.integer(multiplier.group(1)));
        Matcher time = Pattern.compile("(?i)(?:draw(?:ing)?\\s+time|drawn\\s+at|draw\\s+at)\\s*:?\\s*"
                + "(\\d{1,2}:\\d{2}\\s*(?:[ap]\\.?m\\.?)?\\s*(?:ET|EST|EDT|CT|CST|CDT|MT|MST|MDT|PT|PST|PDT)?)").matcher(text);
        if (time.find()) {
            draw.setDrawTimeLocal(ExtractedValues.time(time.group(1)));
            draw.setDrawTimeZoneId(ExtractedValues.zone(time.group(1)));
        }
    }
    private static void put(ExtractionResult result, String key, Object value) { if (value != null) result.getMetadata().put(key, value); }
    private static Integer count(String text) {
        List<String> words = List.of("zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve");
        int index = words.indexOf(text.toLowerCase(Locale.ROOT));
        if (index < 0) return ExtractedValues.integer(text);
        return index;
    }
}
