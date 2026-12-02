package com.lotteryapp.lottery.ingestion;

import com.lotteryapp.common.exception.*;
import com.lotteryapp.lottery.domain.source.*;
import com.lotteryapp.lottery.ingestion.adapter.*;
import com.lotteryapp.lottery.ingestion.model.*;
import com.lotteryapp.lottery.ingestion.reader.*;
import com.lotteryapp.lottery.ingestion.source.DrawSourceClient;
import com.lotteryapp.lottery.repository.SourceRepository;
import com.lotteryapp.lottery.service.SourceHealthService;
import java.time.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class IngestionService {
    private static final Logger log = LoggerFactory.getLogger(IngestionService.class);
    private final SourceRepository sources;
    private final DrawSourceClient client;
    private final DocumentReaders readers;
    private final SourceAdapters adapters;
    private final ExtractionContextFactory contexts;
    private final DrawExtractionValidator validator;
    private final SourceHealthService health;
    private final IngestionAuditService audit;
    @Value("${lottery.ingestion.maxEndpointsPerRequest:12}") private int maxEndpoints;
    @Value("${lottery.ingestion.maxUnresolvedPerRequest:100}") private int maxUnresolved;
    @Value("${lottery.ingestion.maxCachedDocuments:3}") private int maxCachedDocuments;

    public IngestedDraw ingestLatestDraw(Long id, String state) { return ingestLatestDraw(id, state, null, null); }
    public IngestedDraw ingestLatestDrawForSlot(Long id, String state, String slot) {
        Batch batch = run(id, state, SourceCapability.DRAW_LATEST, null, null, null, slot);
        return batch.data.completedDraws().stream().findFirst().orElseThrow(() -> failure(batch));
    }
    public IngestedDraw ingestDrawByDateForSlot(Long id, String state, LocalDate date, String slot) {
        if (date == null) throw new BadRequestException("date is required");
        Batch batch = run(id, state, SourceCapability.DRAW_BY_DATE, date, date, null, slot);
        return withScheduleMetadata(batch.data.completedDraws().stream().findFirst().orElseThrow(() -> failure(batch)), id, state);
    }
    public IngestedDraw ingestLatestDraw(Long id, String state, String key, IngestionIssueLog issues) {
        Batch batch = run(id, state, SourceCapability.DRAW_LATEST, null, null, issues);
        return batch.data.completedDraws().stream().findFirst().orElseThrow(() -> failure(batch));
    }
    public IngestedDraw ingestDrawByDate(Long id, String state, LocalDate date) { return ingestDrawByDate(id, state, null, date, null); }
    public IngestedDraw ingestDrawByDate(Long id, String state, String key, LocalDate date, IngestionIssueLog issues) {
        if (date == null) throw new BadRequestException("date is required");
        Batch batch = run(id, state, SourceCapability.DRAW_BY_DATE, date, date, issues);
        return withScheduleMetadata(batch.data.completedDraws().stream().filter(draw -> date.equals(draw.getDrawDate()))
                .findFirst().orElseThrow(() -> failure(batch)), id, state);
    }
    public List<IngestedDraw> ingestDrawHistory(Long id, String state) { return ingestDrawHistory(id, state, null, null); }
    private IngestedDraw withScheduleMetadata(IngestedDraw draw, Long id, String state) {
        if (draw.getDrawTimeLocal() != null && draw.getDrawTimeZoneId() != null) return draw;
        Batch batch = run(id, state, SourceCapability.SCHEDULE, null, null, null);
        IngestedSchedule schedule = batch.data.schedule();
        var matching = schedule.getDrawTimeSlots() == null ? List.<com.lotteryapp.lottery.dto.gamemode.DrawTimeSlotDto>of()
                : schedule.getDrawTimeSlots().stream().filter(slot -> slot.slotKey().equals(draw.getDrawSlot())).toList();
        LocalTime time = null;
        String zone = null;
        if (matching.size() == 1) {
            time = matching.get(0).drawTimeLocal(); zone = matching.get(0).drawTimeZoneId();
        } else if (batch.request.slots().size() == 1) {
            time = schedule.getDrawTimeLocal(); zone = schedule.getDrawTimeZoneId();
        }
        Map<String, Object> fallback = new LinkedHashMap<>();
        if (draw.getDrawTimeLocal() == null && time != null) {
            draw.setDrawTimeLocal(time); fallback.put("drawTimeLocal", time.toString());
        }
        if (draw.getDrawTimeZoneId() == null && zone != null) {
            draw.setDrawTimeZoneId(zone); fallback.put("drawTimeZoneId", zone);
        }
        if (!fallback.isEmpty()) {
            fallback.put("fieldSources", new LinkedHashMap<>(batch.data.fieldSources()));
            draw.getMeta().put("scheduleFallback", fallback);
        }
        draw.getMeta().put("scheduleLookup", summary(batch));
        updateDrawCompleteness(draw);
        return draw;
    }
    @SuppressWarnings("unchecked")
    private void updateDrawCompleteness(IngestedDraw draw) {
        if (draw.getMeta().get("ingestion") instanceof Map<?, ?> raw) {
            Map<String, Object> details = (Map<String, Object>) raw;
            boolean complete = draw.getJackpotAmount() != null && draw.getCashValue() != null
                    && draw.getDrawTimeLocal() != null && draw.getDrawTimeZoneId() != null;
            details.put("drawMetadataComplete", complete);
            details.put("complete", complete);
            details.put("outcome", complete ? "COMPLETE" : "PARTIAL");
        }
    }
    public List<IngestedDraw> ingestDrawHistory(Long id, String state, String key, IngestionIssueLog issues) {
        return history(run(id, state, SourceCapability.DRAW_HISTORY, null, null, issues));
    }
    public List<IngestedDraw> ingestDrawHistoryRange(Long id, String state, LocalDate start, LocalDate end) {
        return history(run(id, state, SourceCapability.DRAW_HISTORY, start, end, null));
    }
    private List<IngestedDraw> history(Batch batch) {
        var draws = batch.data.completedDraws(); if (draws.isEmpty()) throw failure(batch); return draws;
    }
    public IngestedRules ingestRules(Long id, String state) { return ingestRules(id, state, null, null); }
    public IngestedRules ingestRules(Long id, String state, String key, IngestionIssueLog issues) {
        Batch batch = run(id, state, SourceCapability.RULES, null, null, issues);
        if (batch.data.fieldSources().isEmpty()) throw failure(batch);
        IngestedRules result = batch.data.rules();
        try {
            com.lotteryapp.lottery.domain.gamemode.RulesDefinition.merge(result, batch.request.rules()).validated();
        } catch (BadRequestException exception) {
            Map<String, Object> details = summary(batch); details.put("validationError", exception.getMessage());
            throw new IngestionFailureException("Retrieved rule fields are incomplete or inconsistent",
                    IngestionFailureReason.CHECK_BACK_LATER, details);
        }
        result.setGameModeId(id); result.setStateCode(batch.request.stateCode()); result.setSourceId(batch.data.firstSource());
        result.setFetchedAt(Instant.now()); result.setMeta(summary(batch)); return result;
    }
    public IngestedSchedule ingestSchedule(Long id, String state) { return ingestSchedule(id, state, null, null); }
    public IngestedSchedule ingestSchedule(Long id, String state, String key, IngestionIssueLog issues) {
        Batch batch = run(id, state, SourceCapability.SCHEDULE, null, null, issues);
        if (batch.data.fieldSources().isEmpty()) throw failure(batch);
        IngestedSchedule result = batch.data.schedule();
        result.setGameModeId(id); result.setStateCode(batch.request.stateCode()); result.setSourceId(batch.data.firstSource());
        result.setFetchedAt(Instant.now()); result.setMeta(summary(batch)); return result;
    }
    public IngestedGameList ingestGameList(String state) { return ingestGameList(state, null); }
    public IngestedGameList ingestGameList(String state, IngestionIssueLog issues) {
        if (state == null || state.isBlank()) throw new BadRequestException("stateCode is required");
        Batch batch = run(null, state.trim().toUpperCase(Locale.ROOT), SourceCapability.GAME_LIST, null, null, issues);
        IngestedGameList result = batch.data.catalog();
        if (result.getGames().isEmpty()) throw failure(batch);
        result.setSourceId(batch.data.firstSource()); result.setFetchedAt(Instant.now()); result.setMeta(summary(batch)); return result;
    }
    public Map<String, Object> ingestMetadata(Long id, String state, SourceCapability capability) {
        if (!Set.of(SourceCapability.JACKPOT_AMOUNT, SourceCapability.CASH_VALUE, SourceCapability.DRAW_TIME, SourceCapability.TIME_ZONE).contains(capability))
            throw new BadRequestException("Expected a metadata capability");
        Batch batch = run(id, state, capability, null, null, null);
        if (batch.data.metadata().isEmpty()) throw failure(batch);
        Map<String, Object> result = new LinkedHashMap<>(batch.data.metadata()); result.put("ingestion", summary(batch)); return result;
    }

    public IngestionResult retrieve(Long id, String state, SourceCapability capability, LocalDate start, LocalDate end) {
        return retrieve(id, state, capability, start, end, null);
    }
    public IngestionResult retrieve(Long id, String state, SourceCapability capability, LocalDate start, LocalDate end, String slot) {
        Batch batch = run(id, state, capability, start, end, null, slot, false);
        Map<String, Object> metadata = new LinkedHashMap<>(batch.data.metadata()); metadata.put("ingestion", summary(batch));
        return new IngestionResult(batch.request, batch.data.completedDraws(), List.copyOf(batch.unresolved),
                capability == SourceCapability.RULES ? batch.data.rules() : null,
                capability == SourceCapability.SCHEDULE ? batch.data.schedule() : null,
                capability == SourceCapability.GAME_LIST ? batch.data.catalog() : null,
                metadata, List.copyOf(batch.reports), batch.data.complete());
    }

    private record Batch(ExtractionRequest request, IngestionAccumulator data, List<EndpointReport> reports,
            int eligible, List<IngestedDraw> unresolved) {}

    private Batch run(Long id, String state, SourceCapability capability, LocalDate start, LocalDate end, IngestionIssueLog issueLog) {
        return run(id, state, capability, start, end, issueLog, null);
    }
    private Batch run(Long id, String state, SourceCapability capability, LocalDate start, LocalDate end, IngestionIssueLog issueLog, String slot) {
        return run(id, state, capability, start, end, issueLog, slot, true);
    }
    private Batch run(Long id, String state, SourceCapability capability, LocalDate start, LocalDate end,
            IngestionIssueLog issueLog, String slot, boolean includeOptionalMetadata) {
        ExtractionRequest base = contexts.request(id, state, capability, start, end);
        String selectedSlot = slot == null || slot.isBlank() ? null : slot.trim().toUpperCase(Locale.ROOT);
        if (selectedSlot != null && base.slots().stream().noneMatch(value -> value.slotKey().equals(selectedSlot)))
            throw new BadRequestException("Unknown draw time slot: " + selectedSlot);
        ExtractionRequest request = new ExtractionRequest(base.gameModeId(), base.modeKey(), base.displayName(),
                base.stateCode(), base.capability(), base.start(), base.end(), base.rules(), base.slots(), base.multiState(),
                selectedSlot, base.expectedDraws(), includeOptionalMetadata);
        List<Source> selected = sources.findAll().stream().filter(Source::isEnabled)
                .filter(source -> id == null ? source.getStateCode().equalsIgnoreCase(request.stateCode())
                        : Objects.equals(source.getGameModeId(), id) && (request.multiState()
                        || source.getStateCode().equalsIgnoreCase(request.stateCode()) || source.getStateCode().equalsIgnoreCase("MULTI")))
                .filter(source -> supports(source, capability)).sorted(Comparator.comparingInt(Source::getPriority)
                        .thenComparing(source -> Objects.toString(source.getSourceKey(), "")).thenComparing(Source::getId)).toList();
        Map<String, List<Source>> groups = new LinkedHashMap<>();
        for (Source source : selected) groups.computeIfAbsent(Objects.toString(source.getSourceKey(), "endpoint-" + source.getId()), ignored -> new ArrayList<>()).add(source);
        List<Source> candidates = groups.entrySet().stream().sorted(Comparator
                .comparingInt((Map.Entry<String, List<Source>> entry) -> entry.getValue().stream().mapToInt(Source::getPriority).min().orElse(0))
                .thenComparing(Map.Entry::getKey)).flatMap(entry -> entry.getValue().stream()).toList();
        IngestionAccumulator data = new IngestionAccumulator(request, validator);
        List<EndpointReport> reports = new ArrayList<>();
        List<IngestedDraw> unresolved = new ArrayList<>();
        Batch batch = new Batch(request, data, reports, candidates.size(), unresolved);
        Map<String, SourceDocument> cache = new HashMap<>();
        int attempted = 0;
        for (Source source : candidates) {
            if (++attempted > Math.max(1, maxEndpoints)) break;
            String url = source.getUrlTemplate(), stage = "CONFIGURATION";
            try {
                SourceAdapter adapter = adapters.resolve(source, capability);
                url = adapter.prepareUrl(expand(url, request), request);
                String cacheKey = source.getSourceType() + ":" + url;
                SourceDocument document = cache.get(cacheKey);
                if (document == null) {
                    stage = "DOWNLOAD";
                    var fetched = client.fetch(url, Map.of("Accept", accept(source.getSourceType())));
                    stage = "READ"; document = readers.read(source.getSourceType(), fetched.bytes());
                    if (cache.size() >= Math.max(1, maxCachedDocuments)) cache.clear();
                    cache.put(cacheKey, document);
                }
                stage = "EXTRACT";
                ExtractionResult result = adapter.extract(document, source, request);
                document.issues().forEach(result::issue);
                if (document.truncated()) {
                    result.setSourceExhausted(false);
                    if (document.issues().isEmpty()) result.issue("Reader limit reached; earlier parsed content retained");
                }
                stage = "VALIDATE";
                List<IngestedDraw> valid = new ArrayList<>(), fragments = new ArrayList<>(result.getUnresolved());
                for (IngestedDraw draw : result.getDraws()) {
                    if (draw.getDrawDate() != null && !request.contains(draw.getDrawDate())) continue;
                    stamp(draw, request, source);
                    String problem = validator.normalize(draw, request);
                    if (problem != null) {
                        result.issue("Draw " + draw.getDrawDate() + "/" + draw.getDrawSlot() + ": " + problem);
                        draw.getMeta().put("unresolvedReason", problem);
                        if (problem.contains("unresolved") || problem.contains("not configured") || problem.contains("No rules available")) fragments.add(draw);
                        continue;
                    }
                    if (request.requestedSlot() != null && !request.requestedSlot().equals(draw.getDrawSlot())) continue;
                    valid.add(draw); data.add(draw, result.getIssues());
                }
                result.getDraws().clear(); result.getDraws().addAll(valid);
                validateFields(result, request); data.add(result, source.getId());
                for (IngestedDraw draw : fragments) {
                    stamp(draw, request, source);
                    if (unresolved.size() < Math.max(1, maxUnresolved)) unresolved.add(draw);
                }
                boolean usable = result.hasData() || !fragments.isEmpty();
                IngestionAccumulator endpointData = new IngestionAccumulator(request, validator);
                for (IngestedDraw draw : valid) endpointData.add(draw, result.getIssues());
                endpointData.add(result, source.getId());
                boolean endpointComplete = endpointData.complete() && (capability != SourceCapability.DRAW_BY_DATE || !request.includeOptionalDrawMetadata()
                        || endpointData.drawMetadataComplete());
                var outcome = usable ? (endpointComplete ? EndpointReport.Outcome.COMPLETE : EndpointReport.Outcome.PARTIAL)
                        : result.getIssues().isEmpty() ? EndpointReport.Outcome.NO_APPLICABLE_DATA : EndpointReport.Outcome.FAILED;
                if (!usable) stage = document.issues().isEmpty() ? "EXTRACT" : "READ";
                EndpointReport report = new EndpointReport(source.getId(), source.getSourceKey(), source.getEndpointKey(), url,
                        source.getSourceType(), source.getPriority(), capability, outcome, stage,
                        (int) valid.stream().filter(draw -> validator.complete(draw, request)).count(),
                        fragments.size() + (int) valid.stream().filter(draw -> !validator.complete(draw, request)).count(), result.isSourceExhausted(),
                        List.copyOf(result.getIssues()), Instant.now());
                record(report, issueLog, request, usable, outcome == EndpointReport.Outcome.FAILED); reports.add(report);
                if (data.complete() && (capability != SourceCapability.DRAW_BY_DATE || !request.includeOptionalDrawMetadata() || data.drawAmountsComplete())) break;
            } catch (Exception exception) {
                EndpointReport report = new EndpointReport(source.getId(), source.getSourceKey(), source.getEndpointKey(), url,
                        source.getSourceType(), source.getPriority(), capability, EndpointReport.Outcome.FAILED, stage, 0, 0, false, List.of(message(exception)), Instant.now());
                record(report, issueLog, request, false, true); reports.add(report);
            }
        }
        unresolved.addAll(data.partialDraws());
        for (IngestedDraw draw : unresolved.stream().limit(Math.max(1, maxUnresolved)).toList()) {
            try { audit.unresolved(draw.getSourceId(), id, draw, Objects.toString(draw.getMeta().get("unresolvedReason"),
                    draw.getDrawDate() == null ? "Draw date is unresolved" : "Required draw identity or winning-number data is incomplete")); }
            catch (RuntimeException exception) { log.warn("Could not retain unresolved import: {}", message(exception)); }
        }
        Map<String, Object> summary = summary(batch);
        for (IngestedDraw draw : data.completedDraws()) draw.getMeta().put("ingestion", summary);
        return batch;
    }
    private void stamp(IngestedDraw draw, ExtractionRequest request, Source source) {
        draw.setGameModeId(request.gameModeId()); draw.setStateCode(request.stateCode()); draw.setSourceId(source.getId()); draw.setFetchedAt(Instant.now());
        Map<String, Object> meta = new LinkedHashMap<>(draw.getMeta() == null ? Map.of() : draw.getMeta());
        meta.put("endpointKey", Objects.toString(source.getEndpointKey(), String.valueOf(source.getId())));
        meta.put("sourceUrl", source.getUrlTemplate()); draw.setMeta(meta);
        meta.put("sourceKey", Objects.toString(source.getSourceKey(), "legacy-" + source.getId()));
        meta.put("adapterKey", source.getParserKey()); meta.put("format", source.getSourceType().name());
    }
    private void validateFields(ExtractionResult result, ExtractionRequest request) {
        if (!request.isDrawResult()) {
            String wanted = switch (request.capability()) {
                case JACKPOT_AMOUNT -> "jackpotAmount"; case CASH_VALUE -> "cashValue";
                case DRAW_TIME -> "drawTimeLocal"; case TIME_ZONE -> "drawTimeZoneId"; default -> null;
            };
            if (wanted != null) result.getMetadata().keySet().removeIf(key -> !key.equals(wanted)
                    && !(key.equals("nextDrawDate") && (wanted.equals("jackpotAmount") || wanted.equals("cashValue")))
                    && !((wanted.equals("drawTimeLocal") || wanted.equals("drawTimeZoneId"))
                            && (key.equals("drawTimeLocal") || key.equals("drawTimeZoneId"))));
        }
        IngestedRules rules = result.getRules();
        if (rules != null && rules.getFormatStartDate() != null && request.rules() != null && request.rules().formatStartDate() != null
                && rules.getFormatStartDate().isBefore(request.rules().formatStartDate())) {
            result.issue("Official rule date precedes the active start date; retained for conflict review");
        }
        if (rules != null) {
            if (rules.getWhitePickCount() != null && rules.getWhitePickCount() < 1) { rules.setWhitePickCount(null); result.issue("Invalid main pick count"); }
            if (rules.getRedPickCount() != null && rules.getRedPickCount() < 0) { rules.setRedPickCount(null); result.issue("Invalid bonus pick count"); }
            if (rules.getWhiteMin() != null && rules.getWhiteMin() < 0) { rules.setWhiteMin(null); result.issue("Invalid main minimum"); }
            if (rules.getRedMin() != null && rules.getRedMin() < 0) { rules.setRedMin(null); result.issue("Invalid bonus minimum"); }
            if (rules.getWhiteMax() != null && rules.getWhiteMin() != null && rules.getWhiteMax() < rules.getWhiteMin()) {
                rules.setWhiteMax(null); result.issue("Invalid main range");
            }
            if (rules.getRedMax() != null && rules.getRedMin() != null && rules.getRedMax() < rules.getRedMin()) {
                rules.setRedMax(null); result.issue("Invalid bonus range");
            }
        }
        IngestedSchedule schedule = result.getSchedule();
        if (schedule != null) {
            if (schedule.getDrawDays() != null) schedule.setDrawDays(schedule.getDrawDays().stream().filter(day -> {
                try { DayOfWeek.valueOf(day); return true; }
                catch (RuntimeException ignored) { result.issue("Invalid schedule day: " + day); return false; }
            }).toList());
            if (schedule.getDrawTimeZoneId() != null) try { ZoneId.of(schedule.getDrawTimeZoneId()); }
            catch (DateTimeException exception) { result.issue("Invalid schedule timezone"); schedule.setDrawTimeZoneId(null); }
        }
        if (!result.hasRules()) result.setRules(null);
        if (!result.hasSchedule()) result.setSchedule(null);
    }
    private void record(EndpointReport report, IngestionIssueLog issueLog, ExtractionRequest request, boolean success, boolean failed) {
        try {
            audit.report(report);
            if (success || failed || report.outcome() == EndpointReport.Outcome.NO_APPLICABLE_DATA)
                health.recordOutcome(report.sourceId(), report.capability(), !failed, report.stage() + ": " + String.join("; ", report.issues()));
        } catch (RuntimeException exception) { log.warn("Cannot persist source diagnostics: {}", message(exception)); }
        if (issueLog != null) {
            IngestionCapability capability = IngestionCapability.valueOf(report.capability().name());
            int priority = report.priority() == null ? 0 : report.priority();
            if (success) issueLog.recordSuccess(request.stateCode(), request.modeKey(), capability, priority, report.format().name(), report.endpointKey(), report.url());
            else issueLog.recordFailure(request.stateCode(), request.modeKey(), capability, priority, report.format().name(), report.endpointKey(), report.url(),
                    failed ? IngestionIssueLog.AttemptStatus.PARSE_ERROR : IngestionIssueLog.AttemptStatus.EMPTY_RESPONSE, report.stage() + ": " + String.join("; ", report.issues()), null);
        }
        if (failed) log.warn("Source {} {} failed at {}: {}", report.sourceId(), report.capability(), report.stage(), report.issues());
    }
    private Map<String, Object> summary(Batch batch) {
        Map<String, Object> result = new LinkedHashMap<>();
        boolean complete = batch.data.complete() && (batch.request.capability() != SourceCapability.DRAW_BY_DATE || !batch.request.includeOptionalDrawMetadata()
                || batch.data.drawMetadataComplete());
        result.put("capability", batch.request.capability()); result.put("complete", complete);
        if (batch.request.isDrawResult()) result.put("winningNumbersComplete", batch.data.complete());
        if (batch.request.capability() == SourceCapability.DRAW_BY_DATE)
            result.put("drawMetadataComplete", batch.data.drawMetadataComplete());
        result.put("effectiveStartDate", batch.request.start()); result.put("effectiveEndDate", batch.request.end());
        result.put("requestedSlot", batch.request.requestedSlot());
        result.put("eligibleEndpoints", batch.eligible); result.put("attempts", List.copyOf(batch.reports));
        result.put("fieldSources", new LinkedHashMap<>(batch.data.fieldSources()));
        if (!batch.data.fieldEvidence().isEmpty()) result.put("fieldEvidence", new LinkedHashMap<>(batch.data.fieldEvidence()));
        result.put("unresolvedCount", batch.unresolved.size());
        if (batch.unresolved.size() > Math.max(1, maxUnresolved)) result.put("unresolvedRetentionLimit", Math.max(1, maxUnresolved));
        result.put("outcome", batch.eligible == 0 ? "SOURCE_NOT_CONFIGURED" : complete ? "COMPLETE"
                : !batch.data.completedDraws().isEmpty() || !batch.data.fieldSources().isEmpty() || !batch.unresolved.isEmpty()
                        ? "PARTIAL" : batch.reports.stream().allMatch(report -> report.outcome() == EndpointReport.Outcome.FAILED)
                                ? "FAILED" : "NO_APPLICABLE_DATA");
        if (batch.reports.size() < batch.eligible && (!batch.data.complete()
                || batch.request.capability() == SourceCapability.DRAW_BY_DATE && batch.request.includeOptionalDrawMetadata() && !batch.data.drawAmountsComplete()))
            result.put("limitReached", true);
        return result;
    }
    private IngestionFailureException failure(Batch batch) {
        IngestionFailureReason reason = batch.eligible == 0 ? IngestionFailureReason.SOURCE_NOT_CONFIGURED
                : batch.reports.stream().allMatch(report -> report.outcome() == EndpointReport.Outcome.FAILED)
                        ? IngestionFailureReason.SOURCES_FAILED : IngestionFailureReason.CHECK_BACK_LATER;
        String message = reason == IngestionFailureReason.SOURCE_NOT_CONFIGURED
                ? "No enabled source is configured for " + batch.request.capability() + " and " + batch.request.stateCode()
                : reason == IngestionFailureReason.SOURCES_FAILED ? "All attempted source endpoints failed for " + batch.request.capability()
                        : "No complete matching data returned from the configured sources";
        return new IngestionFailureException(message, reason, summary(batch));
    }
    private boolean supports(Source source, SourceCapability capability) {
        return switch (capability) {
            case GAME_LIST -> source.isSupportsGameList(); case RULES -> source.isSupportsRules(); case SCHEDULE -> source.isSupportsSchedule();
            case DRAW_LATEST -> source.isDrawLatest() || source.isDrawHistory(); case DRAW_BY_DATE -> source.isDrawByDate() || source.isDrawHistory();
            case DRAW_HISTORY -> source.isDrawHistory(); case JACKPOT_AMOUNT -> source.isSupportsJackpotAmount();
            case CASH_VALUE -> source.isSupportsCashValue(); case DRAW_TIME -> source.isSupportsDrawTime(); case TIME_ZONE -> source.isSupportsDrawTimeZone();
        };
    }
    private String expand(String template, ExtractionRequest request) {
        String url = template;
        Map<String, String> values = Map.of("date", String.valueOf(request.start() == null ? request.end() : request.start()),
                "startDate", String.valueOf(request.start()), "endDate", String.valueOf(request.end()), "limit", "10000", "offset", "0", "page", "1");
        for (var entry : values.entrySet()) {
            if (entry.getValue().equals("null") && (url.contains("{" + entry.getKey() + "}") || url.contains("%7B" + entry.getKey() + "%7D")))
                throw new BadRequestException("URL requires a date unavailable in this request: " + entry.getKey());
            url = url.replace("{" + entry.getKey() + "}", entry.getValue()).replace("%7B" + entry.getKey() + "%7D", entry.getValue())
                    .replace("%7b" + entry.getKey() + "%7d", entry.getValue());
        }
        java.net.URI.create(url); return url;
    }
    private String accept(SourceType type) {
        return switch (type) { case HTML -> "text/html"; case CSV -> "text/csv,text/plain"; case PDF -> "application/pdf"; default -> "application/json"; };
    }
    private String message(Exception exception) {
        String text = exception.getMessage() == null ? exception.getClass().getSimpleName() : exception.getMessage();
        return text.substring(0, Math.min(text.length(), 500));
    }
}
