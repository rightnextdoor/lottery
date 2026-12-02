package com.lotteryapp.lottery.ingestion;

import com.lotteryapp.lottery.domain.gamemode.DrawDay;
import com.lotteryapp.lottery.domain.source.SourceCapability;
import com.lotteryapp.lottery.ingestion.adapter.*;
import com.lotteryapp.lottery.ingestion.model.*;
import java.beans.*;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;

final class IngestionAccumulator {
    private final ExtractionRequest request;
    private final DrawExtractionValidator validator;
    private final Map<String, IngestedDraw> draws = new LinkedHashMap<>();
    private final Map<String, IngestedGameList.GameInfo> games = new LinkedHashMap<>();
    private final IngestedRules rules = new IngestedRules();
    private final IngestedSchedule schedule = new IngestedSchedule();
    private final Map<String, Object> fieldSources = new LinkedHashMap<>();
    private final Map<String, Object> fieldEvidence = new LinkedHashMap<>();
    private final Map<String, Object> metadata = new LinkedHashMap<>();
    private static final Set<String> CONTEXT_FIELDS = Set.of("class", "gameModeId", "stateCode", "sourceId", "fetchedAt", "meta", "confirmedFormatChange");
    private Long firstSource;
    private boolean authoritativeStateCatalog;
    private final Set<String> discontinuedGameKeys = new LinkedHashSet<>();

    IngestionAccumulator(ExtractionRequest request, DrawExtractionValidator validator) { this.request = request; this.validator = validator; }

    void add(IngestedDraw incoming, List<String> issues) {
        String key = incoming.getDrawDate() + ":" + incoming.getDrawSlot();
        IngestedDraw current = draws.get(key);
        if (current == null) { draws.put(key, incoming); return; }
        boolean conflict = disagrees(current.getWhiteNumbers(), incoming.getWhiteNumbers(), request.rules().whiteOrdered())
                || disagrees(current.getRedNumbers(), incoming.getRedNumbers(), request.rules().redOrdered());
        if (conflict) {
            if (issues.size() < 50) issues.add("Sources disagree for draw " + key + "; retained the first complete valid result");
            if (!validator.complete(current, request) && validator.complete(incoming, request)) draws.put(key, incoming);
            return;
        }
        if (current.getWhiteNumbers().isEmpty()) current.setWhiteNumbers(incoming.getWhiteNumbers());
        if (current.getRedNumbers().isEmpty()) current.setRedNumbers(incoming.getRedNumbers());
        if (current.getJackpotAmount() == null) current.setJackpotAmount(incoming.getJackpotAmount());
        if (current.getCashValue() == null) current.setCashValue(incoming.getCashValue());
        if (current.getMultiplier() == null) current.setMultiplier(incoming.getMultiplier());
        if (current.getDrawTimeLocal() == null) current.setDrawTimeLocal(incoming.getDrawTimeLocal());
        if (current.getDrawTimeZoneId() == null) current.setDrawTimeZoneId(incoming.getDrawTimeZoneId());
        if (current.getMeta() != null && incoming.getSourceId() != null) {
            @SuppressWarnings("unchecked") List<Long> contributors = (List<Long>) current.getMeta().computeIfAbsent("contributors", ignored -> new ArrayList<Long>());
            if (!contributors.contains(incoming.getSourceId())) contributors.add(incoming.getSourceId());
        }
    }

    void add(ExtractionResult result, Long sourceId) {
        if (firstSource == null && result.hasData()) firstSource = sourceId;
        if (result.getRules() != null) {
            merge(rules, result.getRules(), sourceId);
            var input = result.getRules();
            if (Boolean.TRUE.equals(input.getConfirmedFormatChange()) && input.getFormatStartDate() != null) {
                List<String> required = new ArrayList<>(List.of("formatStartDate", "whiteMin", "whiteMax", "whitePickCount",
                        "whiteOrdered", "whiteAllowRepeats", "redPickCount"));
                if (input.getRedPickCount() != null && input.getRedPickCount() > 0)
                    required.addAll(List.of("redMin", "redMax", "redOrdered", "redAllowRepeats"));
                if (required.stream().allMatch(field -> Objects.equals(fieldSources.get(field), sourceId))) {
                    rules.setConfirmedFormatChange(true); fieldSources.put("confirmedFormatChange", sourceId);
                }
            }
        }
        if (result.getSchedule() != null) merge(schedule, result.getSchedule(), sourceId);
        if (result.getCatalog() != null && result.getCatalog().getGames() != null)
            for (var game : result.getCatalog().getGames()) games.putIfAbsent(game.getGameKey(), game);
        if (result.getCatalog() != null) {
            authoritativeStateCatalog |= result.getCatalog().isAuthoritativeStateCatalog();
            if (result.getCatalog().getDiscontinuedGameKeys() != null)
                discontinuedGameKeys.addAll(result.getCatalog().getDiscontinuedGameKeys());
        }
        String amount = request.capability() == SourceCapability.JACKPOT_AMOUNT ? "jackpotAmount"
                : request.capability() == SourceCapability.CASH_VALUE ? "cashValue" : null;
        if (amount != null && result.getMetadata().get(amount) != null
                && (!metadata.containsKey(amount) || request.requiresPublicationEvidence()
                && publishedAfterRequestedDraw(result.getMetadata().get("nextDrawDate"))
                && !publishedAfterRequestedDraw(metadata.get("nextDrawDate")))) {
            metadata.put(amount, result.getMetadata().get(amount)); fieldSources.put(amount, sourceId);
            metadata.remove("nextDrawDate"); fieldSources.remove("nextDrawDate");
            if (result.getMetadata().get("nextDrawDate") != null) {
                metadata.put("nextDrawDate", result.getMetadata().get("nextDrawDate")); fieldSources.put("nextDrawDate", sourceId);
            }
        }
        result.getMetadata().forEach((key, value) -> {
            if (amount != null && (key.equals(amount) || key.equals("nextDrawDate"))) return;
            if (value != null) { metadata.putIfAbsent(key, value); fieldSources.putIfAbsent(key, sourceId); }
        });
    }

    private void merge(Object target, Object incoming, Long sourceId) {
        try {
            for (PropertyDescriptor property : Introspector.getBeanInfo(target.getClass()).getPropertyDescriptors()) {
                if (CONTEXT_FIELDS.contains(property.getName()) || property.getReadMethod() == null || property.getWriteMethod() == null) continue;
                Object value = property.getReadMethod().invoke(incoming);
                Object existing = property.getReadMethod().invoke(target);
                if (missing(existing) && !missing(value)) {
                    property.getWriteMethod().invoke(target, value);
                    fieldSources.put(property.getName(), sourceId);
                    if (property.getName().equals("formatStartDate") && incoming instanceof IngestedRules input
                            && input.getMeta() != null && input.getMeta().containsKey("formatStartDateEvidence"))
                        fieldEvidence.put("formatStartDate", input.getMeta().get("formatStartDateEvidence"));
                }
            }
        } catch (ReflectiveOperationException | IntrospectionException exception) { throw new IllegalStateException("Cannot merge extracted fields", exception); }
    }
    private boolean missing(Object value) { return value == null || value instanceof Collection<?> collection && collection.isEmpty(); }
    private boolean disagrees(List<Integer> left, List<Integer> right, Boolean ordered) {
        if (left.isEmpty() || right.isEmpty()) return false;
        if (Boolean.TRUE.equals(ordered)) return !left.equals(right);
        List<Integer> a = new ArrayList<>(left), b = new ArrayList<>(right);
        Collections.sort(a); Collections.sort(b); return !a.equals(b);
    }

    List<IngestedDraw> completedDraws() {
        return draws.values().stream().filter(draw -> validator.complete(draw, request))
                .sorted(Comparator.comparing(IngestedDraw::getDrawDate).reversed()
                        .thenComparing(IngestedDraw::getDrawTimeLocal, Comparator.nullsLast(Comparator.reverseOrder()))
                        .thenComparing(IngestedDraw::getDrawSlot)).toList();
    }
    List<IngestedDraw> partialDraws() { return draws.values().stream().filter(draw -> !validator.complete(draw, request)).toList(); }
    IngestedRules rules() { return rules; }
    IngestedSchedule schedule() { return schedule; }
    Map<String, Object> metadata() { return metadata; }
    Map<String, Object> fieldSources() { return fieldSources; }
    Map<String, Object> fieldEvidence() { return fieldEvidence; }
    Long firstSource() { return firstSource; }
    IngestedGameList catalog() { return IngestedGameList.builder().stateCode(request.stateCode()).games(new ArrayList<>(games.values()))
            .authoritativeStateCatalog(authoritativeStateCatalog).discontinuedGameKeys(new LinkedHashSet<>(discontinuedGameKeys)).build(); }

    boolean complete() {
        SourceCapability capability = request.capability();
        if (capability == SourceCapability.GAME_LIST) return !request.multiState() && authoritativeStateCatalog && !games.isEmpty();
        if (capability == SourceCapability.RULES) {
            return rules.getFormatStartDate() != null && rules.getWhiteMin() != null && rules.getWhiteMax() != null
                    && rules.getWhitePickCount() != null && rules.getWhiteOrdered() != null && rules.getWhiteAllowRepeats() != null
                    && rules.getRedPickCount() != null && (rules.getRedPickCount() == 0 || rules.getRedMin() != null && rules.getRedMax() != null);
        }
        if (capability == SourceCapability.SCHEDULE) return schedule.getDrawTimeSlots() != null && !schedule.getDrawTimeSlots().isEmpty()
                || schedule.getDrawDays() != null && !schedule.getDrawDays().isEmpty()
                        && schedule.getDrawTimeLocal() != null && schedule.getDrawTimeZoneId() != null;
        if (!request.includeOptionalDrawMetadata() && (capability == SourceCapability.DRAW_TIME || capability == SourceCapability.TIME_ZONE)) {
            boolean time = metadata.containsKey("drawTimeLocal") || request.slots().stream()
                    .anyMatch(slot -> (request.requestedSlot() == null || request.requestedSlot().equals(slot.slotKey())) && slot.drawTimeLocal() != null);
            boolean zone = metadata.containsKey("drawTimeZoneId") || request.slots().stream()
                    .anyMatch(slot -> (request.requestedSlot() == null || request.requestedSlot().equals(slot.slotKey())) && slot.drawTimeZoneId() != null);
            if (!time || !zone) return false;
        }
        if (!request.isDrawResult()) return (!request.requiresPublicationEvidence()
                || publishedAfterRequestedDraw(metadata.get("nextDrawDate"))) && metadata.containsKey(switch (capability) {
            case JACKPOT_AMOUNT -> "jackpotAmount"; case CASH_VALUE -> "cashValue";
            case DRAW_TIME -> "drawTimeLocal"; case TIME_ZONE -> "drawTimeZoneId"; default -> "";
        });
        if (capability == SourceCapability.DRAW_LATEST) {
            LocalDate latest = latestExpectedDate();
            return latest != null && completedDraws().stream().anyMatch(draw -> draw.getDrawDate().equals(latest));
        }
        if (capability == SourceCapability.DRAW_HISTORY && request.expectedDraws() != null) {
            for (var expected : request.expectedDraws()) {
                if (request.requestedSlot() != null && !request.requestedSlot().equals(expected.slot())) continue;
                IngestedDraw draw = draws.get(expected.date() + ":" + expected.slot());
                if (draw == null || !validator.complete(draw, request)) return false;
            }
            return true;
        }
        if (request.start() == null || request.end() == null || ChronoUnit.DAYS.between(request.start(), request.end()) > 36_600) return false;
        for (LocalDate day = request.start(); !day.isAfter(request.end()); day = day.plusDays(1)) {
            for (var slot : request.slots()) {
                if (request.requestedSlot() != null && !request.requestedSlot().equals(slot.slotKey())) continue;
                if (slot.drawDays() == null || !slot.drawDays().contains(DrawDay.valueOf(day.getDayOfWeek().name()))) continue;
                if (!occurred(day, slot.drawTimeLocal(), slot.drawTimeZoneId())) continue;
                IngestedDraw draw = draws.get(day + ":" + slot.slotKey());
                if (draw == null || !validator.complete(draw, request)) return false;
            }
        }
        return !draws.isEmpty();
    }
    boolean drawMetadataComplete() {
        return !completedDraws().isEmpty() && completedDraws().stream().allMatch(draw ->
                draw.getJackpotAmount() != null && draw.getCashValue() != null
                        && draw.getDrawTimeLocal() != null && draw.getDrawTimeZoneId() != null);
    }
    private boolean publishedAfterRequestedDraw(Object date) {
        if (date == null || request.end() == null) return false;
        try { return LocalDate.parse(date.toString()).isAfter(request.end()); }
        catch (DateTimeException invalid) { return false; }
    }
    boolean drawAmountsComplete() {
        return !completedDraws().isEmpty() && completedDraws().stream().allMatch(draw ->
                draw.getJackpotAmount() != null && draw.getCashValue() != null);
    }
    private LocalDate latestExpectedDate() {
        LocalDate end = request.end();
        if (end == null) return null;
        for (LocalDate day = end; !day.isBefore(end.minusDays(15)); day = day.minusDays(1))
            for (var slot : request.slots()) if ((request.requestedSlot() == null || request.requestedSlot().equals(slot.slotKey()))
                    && slot.drawDays() != null && slot.drawDays().contains(DrawDay.valueOf(day.getDayOfWeek().name()))
                    && occurred(day, slot.drawTimeLocal(), slot.drawTimeZoneId())) return day;
        return null;
    }
    private boolean occurred(LocalDate date, LocalTime time, String zone) {
        ZoneId timezone = ZoneId.of(zone == null || zone.isBlank() ? "America/Chicago" : zone);
        return time == null ? date.isBefore(LocalDate.now(timezone)) : !date.atTime(time).atZone(timezone).toInstant().isAfter(Instant.now());
    }
}
