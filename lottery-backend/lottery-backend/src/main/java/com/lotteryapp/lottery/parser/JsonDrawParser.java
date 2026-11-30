package com.lotteryapp.lottery.parser;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lotteryapp.common.exception.BadRequestException;
import com.lotteryapp.lottery.domain.source.SourceType;
import com.lotteryapp.lottery.ingestion.model.IngestedDraw;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;

@Component
public class JsonDrawParser implements DrawParser {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Override
    public SourceType supportedSourceType() {
        return SourceType.JSON;
    }

    @Override
    public boolean supports(String parserKey) {
        return true;
    }

    @Override
    public List<IngestedDraw> parse(byte[] bytes, Long gameModeId, String stateCode) {
        if (bytes == null || bytes.length == 0) {
            throw new BadRequestException("Draw JSON is empty");
        }

        try {
            JsonNode root = MAPPER.readTree(bytes);

            List<JsonNode> nodes = new ArrayList<>();
            if (root.isArray()) {
                root.forEach(nodes::add);
            } else if (root.has("draws") && root.get("draws").isArray()) {
                root.get("draws").forEach(nodes::add);
            } else if (root.has("results") && root.get("results").isArray()) {
                root.get("results").forEach(nodes::add);
            } else {
                nodes.add(root);
            }

            List<IngestedDraw> out = new ArrayList<>();
            for (JsonNode n : nodes) {
                LocalDate date = readDate(n, "drawDate", "draw_date", "date");
                if (date == null) continue;

                // Prefer explicit pools if present.
                List<Integer> white = readIntArray(n, "whiteNumbers", "white_numbers");
                List<Integer> red = readIntArray(n, "redNumbers", "red_numbers");

                // If not present, fall back to common flattened fields.
                if (white.isEmpty()) {
                    white = readIntArray(n, "numbers", "winningNumbers", "winning_numbers", "winningNumbersCsv");
                }
                if (red.isEmpty()) {
                    red = readIntArray(n, "powerball", "megaBall", "megaball", "bonus", "bonusBall");
                }

                Integer mult = readInt(n, "multiplier", "powerPlay", "power_play", "megaplier");

                Long jackpot = readMoney(n, "jackpotAmount", "jackpot_amount", "jackpot", "estimatedJackpot", "estimated_jackpot");
                Long cash = readMoney(n, "cashValue", "cash_value", "cash", "estimatedCashValue", "estimated_cash_value");

                LocalTime drawTime = readTime(n, "drawTimeLocal", "draw_time_local", "drawTime", "draw_time", "time");
                String tz = readText(n, "drawTimeZoneId", "draw_time_zone_id", "timeZoneId", "time_zone_id", "timezone", "timeZone");

                // If we still have no numbers but the payload has an embedded text field, try extracting.
                if (white.isEmpty()) {
                    String rawText = readText(n, "text", "raw", "body");
                    if (rawText != null) {
                        white = ParserTextSupport.extractInts1to99(rawText);
                    }
                }

                if (white.isEmpty() && red.isEmpty()) {
                    continue;
                }

                Map<String, Object> meta = new LinkedHashMap<>();
                meta.put("whiteCount", white.size());
                meta.put("redCount", red.size());

                out.add(IngestedDraw.builder()
                        .drawDate(date)
                        .whiteNumbers(white)
                        .redNumbers(red)
                        .multiplier(mult)
                        .jackpotAmount(jackpot)
                        .cashValue(cash)
                        .drawTimeLocal(drawTime)
                        .drawTimeZoneId(tz)
                        .meta(meta)
                        .build());
            }

            if (out.isEmpty()) {
                throw new BadRequestException("Parsed draw JSON but no draws found");
            }

            return out;
        } catch (BadRequestException e) {
            throw e;
        } catch (Exception e) {
            throw new BadRequestException("Failed to parse draw JSON: " + e.getMessage());
        }
    }

    private static LocalDate readDate(JsonNode n, String... keys) {
        String s = readText(n, keys);
        if (s == null) return null;

        LocalDate d = ParserTextSupport.parseFlexibleDate(s);
        if (d != null) return d;

        // Try: sometimes date is embedded in longer text
        var matches = ParserTextSupport.findAllDates(s);
        return matches.isEmpty() ? null : matches.get(0).date();
    }

    private static List<Integer> readIntArray(JsonNode n, String... keys) {
        for (String k : keys) {
            JsonNode v = n.get(k);
            if (v == null || v.isNull()) continue;

            if (v.isArray()) {
                List<Integer> out = new ArrayList<>();
                for (JsonNode item : v) {
                    Integer x = asInt(item);
                    if (x != null) out.add(x);
                }
                return out;
            }

            if (v.isTextual()) {
                List<Integer> out = ParserTextSupport.extractInts1to99(v.asText(""));
                if (!out.isEmpty()) return out;
            }

            Integer single = asInt(v);
            if (single != null) return List.of(single);
        }

        return List.of();
    }

    private static Integer readInt(JsonNode n, String... keys) {
        for (String k : keys) {
            JsonNode v = n.get(k);
            Integer x = asInt(v);
            if (x != null) return x;
        }
        return null;
    }

    private static Long readMoney(JsonNode n, String... keys) {
        for (String k : keys) {
            JsonNode v = n.get(k);
            if (v == null || v.isNull()) continue;

            if (v.isNumber()) {
                try {
                    return v.longValue();
                } catch (Exception ignore) {
                }
            }

            String s = v.asText(null);
            if (s == null || s.isBlank()) continue;

            String norm = s.trim().replaceAll("\\s+", " ");
            Matcher m = ParserTextSupport.MONEY.matcher(norm);
            if (m.find()) {
                try {
                    return Long.parseLong(m.group(1).replace(",", ""));
                } catch (Exception ignore) {
                }
            }
        }
        return null;
    }

    private static LocalTime readTime(JsonNode n, String... keys) {
        String s = readText(n, keys);
        if (s == null || s.isBlank()) return null;
        return ParserTextSupport.parseTimeFirst(s);
    }

    private static String readText(JsonNode n, String... keys) {
        for (String k : keys) {
            JsonNode v = n.get(k);
            if (v != null && !v.isNull()) {
                String s = v.asText(null);
                if (s != null && !s.isBlank()) return s;
            }
        }
        return null;
    }

    private static Integer asInt(JsonNode v) {
        if (v == null || v.isNull()) return null;
        try {
            if (v.isInt() || v.isLong()) return v.intValue();
            if (v.isTextual()) {
                String s = v.asText("").trim();
                if (s.isBlank()) return null;
                return Integer.parseInt(s);
            }
        } catch (Exception ignore) {
        }
        return null;
    }
}
