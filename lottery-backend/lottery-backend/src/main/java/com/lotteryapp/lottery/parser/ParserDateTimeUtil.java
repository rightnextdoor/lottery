package com.lotteryapp.lottery.parser;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class ParserDateTimeUtil {

    private ParserDateTimeUtil() {}

    private static final Pattern DATE_ISO = Pattern.compile("\\b\\d{4}-\\d{2}-\\d{2}\\b");
    private static final Pattern DATE_MDY = Pattern.compile("\\b\\d{1,2}[/-]\\d{1,2}[/-]\\d{4}\\b");
    private static final Pattern DATE_MONTH_NAME = Pattern.compile(
            "\\b(?:Jan(?:uary)?|Feb(?:ruary)?|Mar(?:ch)?|Apr(?:il)?|May|Jun(?:e)?|Jul(?:y)?|Aug(?:ust)?|" +
                    "Sep(?:t)?(?:ember)?|Oct(?:ober)?|Nov(?:ember)?|Dec(?:ember)?)\\s+\\d{1,2},\\s*\\d{4}\\b",
            Pattern.CASE_INSENSITIVE
    );

    private static final List<DateTimeFormatter> DATE_FORMATS = List.of(
            DateTimeFormatter.ISO_LOCAL_DATE,
            DateTimeFormatter.ofPattern("M/d/yyyy", Locale.ENGLISH),
            DateTimeFormatter.ofPattern("MM/dd/yyyy", Locale.ENGLISH),
            DateTimeFormatter.ofPattern("M-d-yyyy", Locale.ENGLISH),
            DateTimeFormatter.ofPattern("MM-d-yyyy", Locale.ENGLISH),
            DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.ENGLISH),
            DateTimeFormatter.ofPattern("MMM dd, yyyy", Locale.ENGLISH),
            DateTimeFormatter.ofPattern("MMMM d, yyyy", Locale.ENGLISH),
            DateTimeFormatter.ofPattern("MMMM dd, yyyy", Locale.ENGLISH)
    );

    private static final Pattern TIME_12H = Pattern.compile("\\b(1[0-2]|0?[1-9]):([0-5]\\d)\\s*(AM|PM)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern TIME_24H = Pattern.compile("\\b([01]?\\d|2[0-3]):([0-5]\\d)\\b");

    static LocalDate parseFlexibleDate(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        if (s.isBlank()) return null;

        int tIdx = s.indexOf('T');
        if (tIdx > 0 && s.length() >= 10) {
            String head = s.substring(0, 10);
            LocalDate fromHead = parseFlexibleDate(head);
            if (fromHead != null) return fromHead;
        }

        for (DateTimeFormatter fmt : DATE_FORMATS) {
            try {
                return LocalDate.parse(s, fmt);
            } catch (DateTimeParseException ignore) {}
        }
        return null;
    }

    static LocalDate findFirstDateInText(String text) {
        if (text == null || text.isBlank()) return null;

        Matcher mi = DATE_ISO.matcher(text);
        if (mi.find()) {
            LocalDate d = parseFlexibleDate(mi.group(0));
            if (d != null) return d;
        }

        Matcher mm = DATE_MDY.matcher(text);
        if (mm.find()) {
            LocalDate d = parseFlexibleDate(mm.group(0));
            if (d != null) return d;
        }

        Matcher mn = DATE_MONTH_NAME.matcher(text);
        if (mn.find()) {
            LocalDate d = parseFlexibleDate(mn.group(0));
            if (d != null) return d;
        }

        return null;
    }

    static List<LocalDate> findAllDatesInText(String text) {
        List<LocalDate> out = new ArrayList<>();
        if (text == null || text.isBlank()) return out;

        addDates(out, DATE_ISO, text);
        addDates(out, DATE_MDY, text);
        addDates(out, DATE_MONTH_NAME, text);
        return out;
    }

    private static void addDates(List<LocalDate> out, Pattern p, String text) {
        Matcher m = p.matcher(text);
        while (m.find()) {
            LocalDate d = parseFlexibleDate(m.group(0));
            if (d != null) out.add(d);
        }
    }

    static LocalTime parseFlexibleTime(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        if (s.isBlank()) return null;

        try {
            if (s.length() >= 5 && s.charAt(2) == ':') {
                return LocalTime.parse(s.length() > 8 ? s.substring(0, 8) : s);
            }
        } catch (Exception ignore) {}

        Matcher m12 = TIME_12H.matcher(s);
        if (m12.find()) {
            int hh = Integer.parseInt(m12.group(1));
            int mm = Integer.parseInt(m12.group(2));
            String ap = m12.group(3).toUpperCase(Locale.ROOT);
            if ("PM".equals(ap) && hh != 12) hh += 12;
            if ("AM".equals(ap) && hh == 12) hh = 0;
            return LocalTime.of(hh, mm);
        }

        Matcher m24 = TIME_24H.matcher(s);
        if (m24.find()) {
            int hh = Integer.parseInt(m24.group(1));
            int mm = Integer.parseInt(m24.group(2));
            return LocalTime.of(hh, mm);
        }

        return null;
    }
}
