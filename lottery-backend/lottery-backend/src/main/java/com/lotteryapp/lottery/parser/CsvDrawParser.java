package com.lotteryapp.lottery.parser;

import com.lotteryapp.common.exception.BadRequestException;
import com.lotteryapp.lottery.domain.source.SourceType;
import com.lotteryapp.lottery.ingestion.model.IngestedDraw;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class CsvDrawParser implements DrawParser {

    private static final Pattern INT_1_2 = Pattern.compile("\\b\\d{1,2}\\b");

    @Override
    public SourceType supportedSourceType() {
        return SourceType.CSV;
    }

    @Override
    public boolean supports(String parserKey) {
        // generic
        return true;
    }

    @Override
    public List<IngestedDraw> parse(byte[] bytes, Long gameModeId, String stateCode) {
        if (bytes == null || bytes.length == 0) {
            throw new BadRequestException("CSV is empty");
        }

        String text = new String(bytes, StandardCharsets.UTF_8);
        List<String> lines = Arrays.stream(text.split("\\R"))
                .map(String::trim)
                .filter(s -> !s.isBlank())
                .toList();

        if (lines.isEmpty()) throw new BadRequestException("CSV has no lines");

        List<String> header = parseCsvRow(lines.get(0));
        Map<String, Integer> idx = indexHeader(header);

        Integer dateCol = first(idx, "draw date", "draw_date", "date");
        Integer winningCol = first(idx, "winning numbers", "winning_numbers", "winningnumbers", "numbers");
        Integer multCol = first(idx, "multiplier", "power play", "power_play", "megaplier");

        // optional metadata columns (best-effort)
        Integer jackpotCol = first(idx, "jackpot", "jackpot_amount", "jackpot amount", "estimated jackpot", "estimated_jackpot");
        Integer cashCol = first(idx, "cash value", "cash_value", "cash", "estimated cash value", "estimated_cash_value");
        Integer timeCol = first(idx, "draw time", "draw_time", "time");
        Integer tzCol = first(idx, "time zone", "timezone", "time_zone", "timeZoneId", "time_zone_id");

        if (dateCol == null || winningCol == null) {
            throw new BadRequestException("CSV header missing required columns (draw date / winning numbers)");
        }

        List<IngestedDraw> out = new ArrayList<>();

        for (int i = 1; i < lines.size(); i++) {
            List<String> row = parseCsvRow(lines.get(i));
            if (row.isEmpty()) continue;

            LocalDate date = ParserTextSupport.parseFlexibleDate(cell(row, dateCol));
            if (date == null) continue;

            String winning = cell(row, winningCol);
            if (winning == null || winning.isBlank()) continue;

            // Important: DO NOT assume (5 white + 1 red). State games vary widely.
            // We capture all parsed numbers in whiteNumbers for now.
            // DrawService can later split into white/red using Rules.
            List<Integer> nums = extractInts1to99(winning);
            if (nums.isEmpty()) continue;

            Integer mult = parseInt(cell(row, multCol));
            Long jackpot = parseMoney(cell(row, jackpotCol));
            Long cash = parseMoney(cell(row, cashCol));
            LocalTime drawTime = ParserTextSupport.parseTimeFirst(nz(cell(row, timeCol)));
            String tz = nz(cell(row, tzCol));

            out.add(IngestedDraw.builder()
                    .drawDate(date)
                    .whiteNumbers(nums)
                    .redNumbers(List.of())
                    .multiplier(mult)
                    .jackpotAmount(jackpot)
                    .cashValue(cash)
                    .drawTimeLocal(drawTime)
                    .drawTimeZoneId(tz)
                    .build());
        }

        if (out.isEmpty()) {
            throw new BadRequestException("CSV parsed but no draws were recognized");
        }

        return out;
    }

    private static List<Integer> extractInts1to99(String s) {
        if (s == null) return List.of();
        List<Integer> out = new ArrayList<>();
        Matcher m = INT_1_2.matcher(s);
        while (m.find()) {
            try {
                int v = Integer.parseInt(m.group(0));
                if (v >= 1 && v <= 99) out.add(v);
            } catch (Exception ignore) {
            }
        }
        return out;
    }

    private static String nz(String s) {
        return s == null ? null : s.trim();
    }

    private static Integer parseInt(String s) {
        if (s == null || s.isBlank()) return null;
        try {
            return Integer.parseInt(s.trim());
        } catch (Exception ignore) {
            return null;
        }
    }

    private static Long parseMoney(String s) {
        if (s == null || s.isBlank()) return null;
        return ParserTextSupport.parseMoneyFirst(s);
    }

    private static Integer first(Map<String, Integer> idx, String... keys) {
        for (String k : keys) {
            Integer v = idx.get(normKey(k));
            if (v != null) return v;
        }
        return null;
    }

    private static Map<String, Integer> indexHeader(List<String> header) {
        Map<String, Integer> idx = new HashMap<>();
        for (int i = 0; i < header.size(); i++) {
            String key = normKey(header.get(i));
            if (!key.isBlank()) idx.putIfAbsent(key, i);
        }
        return idx;
    }

    private static String normKey(String s) {
        if (s == null) return "";
        return s.trim().toLowerCase(Locale.ROOT).replace("_", " ");
    }

    private static String cell(List<String> row, Integer col) {
        if (col == null) return null;
        if (col < 0 || col >= row.size()) return null;
        String v = row.get(col);
        if (v == null) return null;
        v = v.trim();
        return v.isBlank() ? null : v;
    }

    // Minimal CSV row parser (supports quotes)
    private static List<String> parseCsvRow(String line) {
        if (line == null) return List.of();
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean inQuotes = false;

        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);

            if (c == '"') {
                // escaped quote
                if (inQuotes && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                    cur.append('"');
                    i++;
                } else {
                    inQuotes = !inQuotes;
                }
                continue;
            }

            if (c == ',' && !inQuotes) {
                out.add(cur.toString());
                cur.setLength(0);
                continue;
            }

            cur.append(c);
        }

        out.add(cur.toString());
        return out;
    }
}
