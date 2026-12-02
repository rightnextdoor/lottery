package com.lotteryapp.lottery.ingestion.adapter;

import com.lotteryapp.lottery.domain.source.*;
import com.lotteryapp.lottery.ingestion.model.*;
import com.lotteryapp.lottery.ingestion.reader.SourceDocument;
import java.time.LocalDate;
import java.util.*;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

@Component
public class StructuredDataAdapter implements SourceAdapter {
    @Override
    public String prepareUrl(String url, ExtractionRequest request) {
        java.net.URI uri = java.net.URI.create(url);
        if (!"data.ny.gov".equalsIgnoreCase(uri.getHost()) || !uri.getPath().startsWith("/resource/")
                || !uri.getPath().endsWith(".json") || url.contains("$where=") || url.toLowerCase(Locale.ROOT).contains("%24where=")) return url;
        List<String> clauses = new ArrayList<>();
        if (request.start() != null) clauses.add("draw_date >= '" + request.start() + "T00:00:00'");
        if (request.end() != null) clauses.add("draw_date < '" + request.end().plusDays(1) + "T00:00:00'");
        return clauses.isEmpty() ? url : url + (uri.getRawQuery() == null ? "?" : "&") + "$where="
                + java.net.URLEncoder.encode(String.join(" AND ", clauses), java.nio.charset.StandardCharsets.UTF_8);
    }
    public boolean supports(Source source, SourceCapability capability) {
        return switch (source.getSourceType()) {
            case CSV -> java.util.Set.of(SourceCapability.DRAW_LATEST, SourceCapability.DRAW_BY_DATE, SourceCapability.DRAW_HISTORY).contains(capability);
            case JSON, API -> true;
            default -> false;
        };
    }

    public ExtractionResult extract(SourceDocument document, Source source, ExtractionRequest request) {
        ExtractionResult result = new ExtractionResult();
        result.setSourceExhausted(!document.truncated());
        if (document.json() != null) {
            json(document.json(), request, result);
            JsonNode root = document.json();
            var limit = java.util.regex.Pattern.compile("(?:\\$limit|limit)=(\\d+)").matcher(source.getUrlTemplate());
            int pageSize = limit.find() ? Integer.parseInt(limit.group(1)) : 10_000;
            if (records(root).size() >= pageSize || root.has("hasMore") && root.get("hasMore").asBoolean()
                    || root.has("next") && !root.get("next").isNull() && !root.get("next").asText().isBlank())
                result.setSourceExhausted(false);
        }
        else csv(document.rows(), source, request, result);
        return result;
    }

    private void csv(List<List<String>> rows, Source source, ExtractionRequest request, ExtractionResult result) {
        if (rows.isEmpty()) return;
        List<String> header = rows.get(0).stream().map(ExtractedValues::normalize).toList();
        boolean texas = ExtractedValues.host(source.getUrlTemplate()).equals("texaslottery.com");
        if (!texas && (!header.contains("drawdate") && !header.contains("date")))
            throw new IllegalArgumentException("CSV layout has no recognized draw-date column");
        int firstRow = texas && !header.contains("year") ? 0 : 1;
        for (int i = firstRow; i < rows.size(); i++) {
            List<String> row = rows.get(i);
            try {
                LocalDate date = texas ? LocalDate.of(Integer.parseInt(row.get(3)), Integer.parseInt(row.get(1)),
                        Integer.parseInt(row.get(2))) : ExtractedValues.date(cell(row, header, "drawdate", "date"));
                if (date != null && !request.contains(date)) continue;
                List<Integer> white = new ArrayList<>();
                List<Integer> red = new ArrayList<>();
                String label = texas ? row.get(0) : cell(row, header, "game", "gamename", "drawslot", "session");
                Integer multiplier = null;
                if (texas) {
                    if (!ExtractedValues.matchesGame(label, request)) {
                        result.issue("CSV row " + (i + 1) + " identifies a different game: " + label); continue;
                    }
                    if (request.rules() == null) throw new IllegalArgumentException("Rules are needed for Texas column layout");
                    int main = request.rules().whitePickCount();
                    int bonus = request.rules().redPickCount();
                    for (int n = 0; n < main; n++) white.add(Integer.parseInt(row.get(4 + n)));
                    for (int n = 0; n < bonus; n++) red.add(Integer.parseInt(row.get(4 + main + n)));
                    if (bonus > 0 && row.size() > 4 + main + bonus)
                        multiplier = ExtractedValues.integer(row.get(4 + main + bonus));
                } else {
                    String winning = cell(row, header, "winningnumbers", "numbers", "whitenumbers");
                    if (winning != null) white.addAll(mainNumbers(winning, request));
                    else {
                        for (int n = 0; n < header.size(); n++)
                            if (header.get(n).matches("(?:num|number|ball|whiteball|winningnumber)[0-9]+"))
                                white.add(Integer.parseInt(row.get(n)));
                    }
                    red.addAll(ExtractedValues.numbers(cell(row, header, "powerball", "megaball", "bonusball", "rednumbers")));
                    multiplier = ExtractedValues.integer(cell(row, header, "multiplier", "powerplay", "megaplier"));
                }
                IngestedDraw draw = IngestedDraw.builder().drawDate(date).drawSlot(ExtractedValues.slot(label))
                        .whiteNumbers(white).redNumbers(red).multiplier(multiplier)
                        .drawTimeLocal(ExtractedValues.time(cell(row, header, "drawtime", "time")))
                        .drawTimeZoneId(cell(row, header, "timezone", "drawtimezoneid"))
                        .jackpotAmount(ExtractedValues.money(cell(row, header, "jackpot", "jackpotamount")))
                        .cashValue(ExtractedValues.money(cell(row, header, "cashvalue", "cash"))).build();
                add(draw, result);
            } catch (RuntimeException exception) {
                result.issue("CSV row " + (i + 1) + ": " + exception.getMessage());
            }
        }
    }

    private String cell(List<String> row, List<String> header, String... keys) {
        for (String key : keys) { int position = header.indexOf(key); if (position >= 0 && position < row.size()) return row.get(position); }
        return null;
    }

    private void json(JsonNode root, ExtractionRequest request, ExtractionResult result) {
        if (Set.of(com.lotteryapp.lottery.domain.source.SourceCapability.JACKPOT_AMOUNT,
                com.lotteryapp.lottery.domain.source.SourceCapability.CASH_VALUE,
                com.lotteryapp.lottery.domain.source.SourceCapability.DRAW_TIME,
                com.lotteryapp.lottery.domain.source.SourceCapability.TIME_ZONE).contains(request.capability())) {
            Map<String, Object> values = result.getMetadata();
            Object[] data = {money(root, "jackpotAmount", "jackpot"), money(root, "cashValue", "cash"),
                    ExtractedValues.time(text(root, "drawTimeLocal", "drawTime")), text(root, "drawTimeZoneId", "timeZoneId")};
            String[] keys = {"jackpotAmount", "cashValue", "drawTimeLocal", "drawTimeZoneId"};
            for (int i = 0; i < keys.length; i++) if (data[i] != null) values.put(keys[i], data[i]);
            var nextDate = ExtractedValues.date(text(root, "nextDrawDate", "nextDrawingDate"));
            if (nextDate != null) values.put("nextDrawDate", nextDate);
            return;
        }
        if (request.capability() == SourceCapability.RULES) {
            JsonNode node = root.has("rules") ? root.get("rules") : root;
            IngestedRules rules = new IngestedRules();
            rules.setFormatStartDate(ExtractedValues.date(text(node, "formatStartDate", "effectiveDate")));
            if (node.has("confirmedFormatChange") && node.get("confirmedFormatChange").isBoolean())
                rules.setConfirmedFormatChange(node.get("confirmedFormatChange").asBoolean());
            rules.setWhiteMin(number(node, "whiteMin")); rules.setWhiteMax(number(node, "whiteMax"));
            rules.setWhitePickCount(number(node, "whitePickCount"));
            rules.setRedMin(number(node, "redMin")); rules.setRedMax(number(node, "redMax"));
            rules.setRedPickCount(number(node, "redPickCount"));
            rules.setWhiteOrdered(bool(node, "whiteOrdered", result)); rules.setWhiteAllowRepeats(bool(node, "whiteAllowRepeats", result));
            rules.setRedOrdered(bool(node, "redOrdered", result)); rules.setRedAllowRepeats(bool(node, "redAllowRepeats", result));
            if (node.has("supportedPlayTypes") && node.get("supportedPlayTypes").isArray()) {
                Set<com.lotteryapp.lottery.domain.gamemode.PlayType> types = new LinkedHashSet<>();
                for (JsonNode type : node.get("supportedPlayTypes")) try {
                    types.add(com.lotteryapp.lottery.domain.gamemode.PlayType.valueOf(type.asText().toUpperCase(Locale.ROOT)));
                } catch (IllegalArgumentException exception) { result.issue("Unsupported play type: " + type.asText()); }
                if (!types.isEmpty()) rules.setSupportedPlayTypes(types);
            }
            if (node.has("winningConditions") && node.get("winningConditions").isArray()) {
                List<com.lotteryapp.lottery.domain.gamemode.WinningCondition> conditions = new ArrayList<>();
                for (JsonNode condition : node.get("winningConditions")) try {
                    Integer white = number(condition, "whiteMatches"), red = number(condition, "redMatches");
                    if (white == null || red == null || white < 0 || red < 0) throw new IllegalArgumentException("Missing/invalid match counts");
                    var type = com.lotteryapp.lottery.domain.gamemode.PlayType.valueOf(text(condition, "playType"));
                    conditions.add(new com.lotteryapp.lottery.domain.gamemode.WinningCondition(type, white, red));
                } catch (RuntimeException exception) { result.issue("Invalid winning condition: " + exception.getMessage()); }
                if (!conditions.isEmpty()) rules.setWinningConditions(conditions);
            }
            result.setRules(rules);
            return;
        }
        if (request.capability() == SourceCapability.SCHEDULE) {
            JsonNode node = root.has("schedule") ? root.get("schedule") : root;
            List<String> days = new ArrayList<>();
            JsonNode values = node.get("drawDays");
            if (values != null && values.isArray()) values.forEach(value -> days.add(value.asText().toUpperCase(Locale.ROOT)));
            IngestedSchedule schedule = IngestedSchedule.builder().drawDays(days)
                    .drawTimeLocal(ExtractedValues.time(text(node, "drawTimeLocal", "drawTime")))
                    .drawTimeZoneId(text(node, "drawTimeZoneId", "timeZoneId")).build();
            if (node.has("drawTimeSlots") && node.get("drawTimeSlots").isArray()) {
                List<com.lotteryapp.lottery.dto.gamemode.DrawTimeSlotDto> slots = new ArrayList<>();
                Set<String> slotKeys = new HashSet<>();
                boolean valid = true;
                for (JsonNode slot : node.get("drawTimeSlots")) try {
                    Set<com.lotteryapp.lottery.domain.gamemode.DrawDay> slotDays = new LinkedHashSet<>();
                    if (slot.has("drawDays")) for (JsonNode day : slot.get("drawDays"))
                        slotDays.add(com.lotteryapp.lottery.domain.gamemode.DrawDay.valueOf(day.asText().toUpperCase(Locale.ROOT)));
                    String key = text(slot, "slotKey"), label = text(slot, "label"), zone = text(slot, "drawTimeZoneId");
                    var time = ExtractedValues.time(text(slot, "drawTimeLocal"));
                    if (key == null || key.isBlank() || slotDays.isEmpty() || time == null || zone == null)
                        throw new IllegalArgumentException("Incomplete time slot");
                    key = key.toUpperCase(Locale.ROOT);
                    if (!key.matches("[A-Z0-9_]{1,40}") || !slotKeys.add(key)) throw new IllegalArgumentException("Invalid or duplicate slot key");
                    java.time.ZoneId.of(zone);
                    slots.add(new com.lotteryapp.lottery.dto.gamemode.DrawTimeSlotDto(key.toUpperCase(Locale.ROOT),
                            label == null || label.isBlank() ? key : label, slotDays, time, zone));
                } catch (RuntimeException exception) { valid = false; result.issue("Invalid schedule slot: " + exception.getMessage()); }
                if (valid && !slots.isEmpty()) schedule.setDrawTimeSlots(slots);
            }
            result.setSchedule(schedule);
            return;
        }
        List<JsonNode> records = records(root);
        if (request.capability() == SourceCapability.GAME_LIST) {
            List<IngestedGameList.GameInfo> games = new ArrayList<>();
            for (JsonNode node : records) {
                String name = text(node, "displayName", "name", "title");
                if (name == null || name.isBlank()) continue;
                String key = text(node, "gameKey", "key", "id", "gameId");
                if (com.lotteryapp.lottery.domain.gamemode.GameIdentity.addon(name)) continue;
                String declaredScope = text(node, "scope");
                com.lotteryapp.lottery.domain.gamemode.GameScope scope = null;
                if (declaredScope != null) {
                    try { scope = com.lotteryapp.lottery.domain.gamemode.GameScope.valueOf(declaredScope.toUpperCase(Locale.ROOT)); }
                    catch (IllegalArgumentException exception) { result.issue("Unknown game scope; state-only discovery fallback will apply: " + declaredScope); }
                }
                games.add(IngestedGameList.GameInfo.builder().gameKey(key == null ? name : key).displayName(name)
                        .scope(scope).officialUrl(text(node, "officialUrl", "gameUrl")).build());
            }
            if (!games.isEmpty()) result.setCatalog(IngestedGameList.builder().stateCode(request.stateCode()).games(games).build());
            return;
        }
        for (JsonNode node : records) {
            try {
                LocalDate date = ExtractedValues.date(text(node, "drawDate", "draw_date", "date"));
                if (date != null && !request.contains(date)) continue;
                IngestedDraw draw = IngestedDraw.builder().drawDate(date)
                        .whiteNumbers(mainNumbers(node, request))
                        .redNumbers(numbers(node, "redNumbers", "red_numbers", "powerball", "megaBall", "megaball", "bonusBall"))
                        .drawSlot(text(node, "drawSlot", "session"))
                        .multiplier(number(node, "multiplier", "powerPlay", "megaplier"))
                        .drawTimeLocal(ExtractedValues.time(text(node, "drawTimeLocal", "draw_time", "time")))
                        .drawTimeZoneId(text(node, "drawTimeZoneId", "timezone"))
                        .jackpotAmount(money(node, "jackpotAmount", "jackpot"))
                        .cashValue(money(node, "cashValue", "cash")).build();
                if (draw.getWhiteNumbers().isEmpty() && draw.getRedNumbers().isEmpty()) result.issue("JSON record has no recognized winning-number fields");
                add(draw, result);
            } catch (RuntimeException exception) { result.issue("JSON draw: " + exception.getMessage()); }
        }
    }

    private List<JsonNode> records(JsonNode root) {
        JsonNode values = root;
        if (!root.isArray()) for (String key : List.of("draws", "results", "data", "items", "games"))
            if (root.has(key) && root.get(key).isArray()) { values = root.get(key); break; }
        List<JsonNode> result = new ArrayList<>();
        if (values.isArray()) values.forEach(result::add); else result.add(values);
        return result;
    }
    private String text(JsonNode node, String... keys) {
        for (String key : keys) if (node.has(key) && !node.get(key).isNull()) return node.get(key).asText();
        return null;
    }
    private List<Integer> mainNumbers(JsonNode node, ExtractionRequest request) {
        String[] keys = {"whiteNumbers", "white_numbers", "winning_numbers", "winningNumbers", "numbers"};
        for (String key : keys) if (node.has(key) && node.get(key).isTextual()) return mainNumbers(node.get(key).asText(), request);
        return numbers(node, keys);
    }
    private List<Integer> mainNumbers(String value, ExtractionRequest request) {
        if (request.rules() != null && Boolean.TRUE.equals(request.rules().whiteOrdered()) && request.rules().whiteMax() <= 9
                && value.trim().matches("\\d{" + request.rules().whitePickCount() + "}"))
            return value.trim().chars().mapToObj(character -> character - '0').toList();
        return ExtractedValues.numbers(value);
    }
    private Integer number(JsonNode node, String... keys) { return ExtractedValues.integer(text(node, keys)); }
    private Boolean bool(JsonNode node, String key, ExtractionResult result) {
        if (!node.has(key) || node.get(key).isNull()) return null;
        if (!node.get(key).isBoolean()) { result.issue(key + " must be boolean"); return null; }
        return node.get(key).asBoolean();
    }
    private List<Integer> numbers(JsonNode node, String... keys) {
        for (String key : keys) if (node.has(key) && !node.get(key).isNull()) {
            JsonNode value = node.get(key);
            if (!value.isArray()) return ExtractedValues.numbers(value.asText());
            List<Integer> values = new ArrayList<>();
            for (JsonNode number : value) {
                Integer parsed = ExtractedValues.integer(number.asText());
                if (parsed == null) throw new IllegalArgumentException("Invalid number in " + key);
                values.add(parsed);
            }
            return values;
        }
        return new ArrayList<>();
    }
    private Long money(JsonNode node, String... keys) {
        String text = text(node, keys);
        if (text == null) return null;
        return ExtractedValues.money(text.startsWith("$") ? text : "$" + text);
    }
    private void add(IngestedDraw draw, ExtractionResult result) {
        if (draw.getWhiteNumbers().isEmpty() && draw.getRedNumbers().isEmpty()) return;
        if (draw.getDrawDate() == null) result.getUnresolved().add(draw);
        else result.getDraws().add(draw);
    }
}
