package com.lotteryapp.lottery.ingestion.adapter;

import java.math.BigDecimal;
import java.time.*;
import java.time.format.*;
import java.util.*;
import java.util.regex.*;

public final class ExtractedValues {
    private ExtractedValues() {}
    private static final Pattern NUMBERS = Pattern.compile("(?<![\\d.])\\d{1,3}(?![\\d.])");
    private static final Pattern NEGATIVE = Pattern.compile("(?:^|[\\s,])-\\d");
    private static final Pattern NON_ALNUM = Pattern.compile("[^a-z0-9]");
    private static final Pattern SLOTS = Pattern.compile("\\b(MORNING|DAY|EVENING|NIGHT|MIDDAY)\\b");
    private static final Pattern DATES = Pattern.compile(
            "\\b(?:\\d{4}-\\d{2}-\\d{2}|\\d{1,2}[/-]\\d{1,2}[/-]\\d{4}|"
            + "(?:Jan(?:uary)?|Feb(?:ruary)?|Mar(?:ch)?|Apr(?:il)?|May|Jun(?:e)?|Jul(?:y)?|Aug(?:ust)?|"
            + "Sep(?:t(?:ember)?)?|Oct(?:ober)?|Nov(?:ember)?|Dec(?:ember)?)\\s+\\d{1,2},?\\s+\\d{4})\\b", Pattern.CASE_INSENSITIVE);
    private static final List<DateTimeFormatter> DATES_FORMATS = List.of(
            DateTimeFormatter.ISO_LOCAL_DATE, DateTimeFormatter.ofPattern("M/d/uuuu"),
            DateTimeFormatter.ofPattern("M-d-uuuu"), DateTimeFormatter.ofPattern("MMM d, uuuu", Locale.US),
            DateTimeFormatter.ofPattern("MMMM d, uuuu", Locale.US), DateTimeFormatter.ofPattern("MMM d uuuu", Locale.US),
            DateTimeFormatter.ofPattern("MMMM d uuuu", Locale.US)).stream().map(format ->
                    new DateTimeFormatterBuilder().parseCaseInsensitive().append(format).toFormatter(Locale.US)
                            .withResolverStyle(ResolverStyle.STRICT)).toList();
    public record DatedText(LocalDate date, int start, int end) {}

    public static LocalDate date(String text) {
        if (text == null) return null;
        if (text.matches("^\\d{4}-\\d{2}-\\d{2}T.*")) text = text.substring(0, 10);
        Matcher match = DATES.matcher(text);
        if (!match.find()) return null;
        String value = match.group().replaceAll("(?i)Sept(?=\\s)", "Sep");
        for (DateTimeFormatter format : DATES_FORMATS) {
            try { return LocalDate.parse(value, format); }
            catch (DateTimeParseException ignored) { }
        }
        return null;
    }
    public static List<DatedText> dates(String text) {
        List<DatedText> result = new ArrayList<>();
        Matcher matcher = DATES.matcher(text == null ? "" : text);
        while (matcher.find()) {
            LocalDate date = date(matcher.group());
            if (date != null) result.add(new DatedText(date, matcher.start(), matcher.end()));
        }
        return result;
    }
    public static List<Integer> numbers(String value) {
        List<Integer> result = new ArrayList<>();
        if (value == null) return result;
        if (NEGATIVE.matcher(value).find())
            throw new IllegalArgumentException("Negative winning-number token");
        Matcher matcher = NUMBERS.matcher(value);
        while (matcher.find()) result.add(Integer.parseInt(matcher.group()));
        return result;
    }
    public static Integer integer(String value) {
        try { return Integer.valueOf(value.trim()); } catch (RuntimeException ignored) { return null; }
    }
    public static String normalize(String text) {
        return text == null ? "" : NON_ALNUM.matcher(text.toLowerCase(Locale.ROOT)).replaceAll("");
    }
    public static boolean matchesGame(String text, ExtractionRequest request) {
        String value = normalize(text);
        String canonical = normalize(request.modeKey() == null ? "" : request.modeKey().replaceFirst("^[A-Z]{2}_", ""));
        String display = normalize(request.displayName());
        return !canonical.isBlank() && value.contains(canonical) || !display.isBlank() && value.contains(display);
    }
    public static String host(String url) {
        return java.net.URI.create(url.replaceAll("\\{[^}]+}", "value")).getHost().toLowerCase(Locale.ROOT).replaceFirst("^www\\.", "");
    }
    public static Long money(String text) {
        if (text == null) return null;
        Matcher matcher = Pattern.compile("(?i)\\$\\s*([\\d,]+(?:\\.\\d+)?)\\s*(billion|million|thousand|bn|[mbk])?").matcher(text);
        if (!matcher.find()) return null;
        BigDecimal number = new BigDecimal(matcher.group(1).replace(",", ""));
        String unit = matcher.group(2);
        if (unit != null) number = number.multiply(BigDecimal.valueOf(switch (unit.toLowerCase(Locale.ROOT).charAt(0)) {
            case 'b' -> 1_000_000_000L; case 'm' -> 1_000_000L; default -> 1_000L;
        }));
        try { return number.longValueExact(); } catch (ArithmeticException ignored) { return null; }
    }
    public static LocalTime time(String text) {
        if (text == null) return null;
        String clean = text.replaceAll("(?i)a\\.m\\.", "AM").replaceAll("(?i)p\\.m\\.", "PM");
        Matcher twelve = Pattern.compile("(?i)\\b(\\d{1,2})(?::(\\d{2}))?\\s*(AM|PM)\\b").matcher(clean);
        if (twelve.find()) {
            int hour = Integer.parseInt(twelve.group(1));
            if (hour < 1 || hour > 12) return null;
            int minute = twelve.group(2) == null ? 0 : Integer.parseInt(twelve.group(2));
            try { return LocalTime.of(hour % 12 + (twelve.group(3).equalsIgnoreCase("PM") ? 12 : 0), minute); }
            catch (DateTimeException ignored) { return null; }
        }
        Matcher matcher = Pattern.compile("(?i)\\b(\\d{1,2}):(\\d{2})(?::(\\d{2}))?\\s*(AM|PM)?\\b").matcher(clean);
        if (!matcher.find()) return null;
        int hour = Integer.parseInt(matcher.group(1));
        String period = matcher.group(4);
        if (period != null) hour = hour % 12 + (period.equalsIgnoreCase("PM") ? 12 : 0);
        try { return LocalTime.of(hour, Integer.parseInt(matcher.group(2))); }
        catch (DateTimeException ignored) { return null; }
    }
    public static String zone(String text) {
        if (text == null) return null;
        Matcher iana = Pattern.compile("\\b[A-Za-z_]+/[A-Za-z_/]+\\b").matcher(text);
        while (iana.find()) if (ZoneId.getAvailableZoneIds().contains(iana.group())) return iana.group();
        Matcher abbreviation = Pattern.compile("\\b(ET|EST|EDT|CT|CST|CDT|MT|MST|MDT|PT|PST|PDT)\\b").matcher(text);
        if (!abbreviation.find()) return null;
        return switch (abbreviation.group().charAt(0)) {
            case 'E' -> "America/New_York"; case 'C' -> "America/Chicago";
            case 'M' -> "America/Denver"; default -> "America/Los_Angeles";
        };
    }
    public static String slot(String text) {
        String upper = text == null ? "" : text.toUpperCase(Locale.ROOT);
        Matcher match = SLOTS.matcher(upper);
        if (match.find()) return match.group().equals("MIDDAY") ? "DAY" : match.group();
        return null;
    }
}
