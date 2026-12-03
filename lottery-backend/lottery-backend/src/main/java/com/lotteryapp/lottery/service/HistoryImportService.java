package com.lotteryapp.lottery.service;

import com.lotteryapp.common.exception.*;
import com.lotteryapp.lottery.domain.gamemode.*;
import com.lotteryapp.lottery.domain.history.*;
import com.lotteryapp.lottery.dto.draw.response.HistoryImportResponse;
import com.lotteryapp.lottery.repository.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.*;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;
import java.time.*;
import java.util.*;

@Service @RequiredArgsConstructor
public class HistoryImportService {
    private final GameModeRepository games;
    private final HistoryImportJobRepository jobs;
    private final SynchronizationJobRepository synchronizationJobs;
    private final SourceRepository sources;
    private final HistoryCoverageService coverage;
    private final DrawScheduleService schedules;
    private final RuleChangeService rules;
    private final PlatformTransactionManager transactions;
    @org.springframework.beans.factory.annotation.Value("${lottery.historyImport.maxAttempts:3}")
    private int maxAttempts;
    private final JsonMapper mapper = JsonMapper.builder().build();

    public record Plan(Long gameModeId, long formatVersion, long generation, String token, String stateCode,
            LocalDate start, LocalDate end) {}
    private <T> T transaction(java.util.function.Function<org.springframework.transaction.TransactionStatus, T> action) {
        TransactionTemplate tx = new TransactionTemplate(transactions);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return tx.execute(action::apply);
    }
    public HistoryImportResponse queue(Long id, LocalDate start, LocalDate end, boolean retry) {
        return transaction(tx -> {
            GameMode mode = rules.activateDueForGame(id);
            coverage.prepareKnownCalendar(mode);
            HistoryImportJob job = jobs.findLocked(id).orElseGet(() -> jobs.save(new HistoryImportJob(id)));
            if (mode.getLifecycle() == GameLifecycle.DISCONTINUED) {
                job.setStatus(HistoryImportStatus.CANCELLED); job.setReason("GAME_DISCONTINUED");
                job.setLeaseToken(null); job.setLeaseUntil(null); job.setRetryAt(null);
                return response(job);
            }
            String blocker = blocker(mode);
            if (blocker != null) {
                if (job.getLeaseToken() != null) job.setGeneration(job.getGeneration() + 1);
                job.setLeaseToken(null); job.setLeaseUntil(null); job.setFormatVersion(mode.getFormatVersion());
                job.setRangeStart(mode.getRules() == null ? null : mode.getRules().getFormatStartDate());
                job.setStatus(HistoryImportStatus.WAITING_FOR_SETUP); job.setReason(blocker);
                job.setMessage(blocker.equals("NO_HISTORY_SOURCE") ? "Configure an enabled history source"
                        : "History import is waiting for rules, their start date, and a draw schedule");
                job.setUpdatedAt(Instant.now());
                return response(job);
            }
            LocalDate from = mode.getRules().getFormatStartDate(), latest = coverage.latestCompleted(mode);
            LocalDate to = end == null || end.isAfter(latest) ? latest : end;
            if (start != null && start.isAfter(to) && !to.isBefore(from)) throw new BadRequestException("History start date is after the available end date");
            String fingerprint = coverage.fingerprint(mode);
            boolean reset = job.getRangeStart() == null || job.getFormatVersion() != mode.getFormatVersion()
                    || !from.equals(job.getRangeStart()) || !fingerprint.equals(job.getCalendarFingerprint());
            if (reset) to = latest;
            if (!reset && retry && running(job)) return response(job);
            if (!reset && !retry && end == null && job.getRangeEnd() != null) to = job.getRangeEnd();
            if (!reset && !retry && end == null && Set.of(HistoryImportStatus.COMPLETE, HistoryImportStatus.INCOMPLETE)
                    .contains(job.getStatus())) return response(job);
            boolean extend = job.getRangeEnd() != null && to.isAfter(job.getRangeEnd());
            if (!reset && retry && !extend && job.getStatus() == HistoryImportStatus.COMPLETE
                    && !job.isDerivedStateDirty() && coverage.coverage(mode, from, job.getRangeEnd(), null).ready())
                return response(job);
            if (reset || retry || extend || job.getStatus() == HistoryImportStatus.WAITING_FOR_SETUP) {
                LocalDate workStart = from;
                boolean unfinished = Set.of(HistoryImportStatus.WAITING_FOR_IMPORT, HistoryImportStatus.RETRY_WAIT,
                        HistoryImportStatus.IMPORTING).contains(job.getStatus());
                if (!reset && !retry && extend && !unfinished) workStart = job.getRangeEnd().plusDays(1);
                if (!reset && !retry && unfinished && job.getWorkStart() != null) workStart = job.getWorkStart();
                job.setGeneration(job.getGeneration() + 1); job.setFormatVersion(mode.getFormatVersion());
                job.setRangeStart(from);
                job.setRangeEnd(!reset && job.getRangeEnd() != null && job.getRangeEnd().isAfter(to) ? job.getRangeEnd() : to);
                job.setWorkStart(workStart); job.setCalendarFingerprint(fingerprint);
                job.setStatus(HistoryImportStatus.WAITING_FOR_IMPORT); job.setRetryAt(null);
                job.setLeaseToken(null); job.setLeaseUntil(null); job.setAttempts(0);
                job.setReason(null); job.setMessage("Waiting for background history import"); job.setDetailsJson(null);
                job.setCompletedAt(null);
                if (reset) { job.setInsertedDraws(0); job.setProcessedDraws(0); }
            }
            job.setUpdatedAt(Instant.now());
            if (!running(job)) {
                var state = coverage.coverage(mode, job.getRangeStart(), job.getRangeEnd(), null);
                job.setExpectedDraws(state.expected()); job.setAvailableDraws(state.available()); job.setMissingDraws(state.missing().size());
                if (state.ready() && !job.isDerivedStateDirty()) {
                    job.setStatus(HistoryImportStatus.COMPLETE); job.setReason(null);
                    job.setMessage("Draw history coverage is complete"); job.setCompletedAt(Instant.now());
                } else if (!state.ready() && !hasSource(mode)) {
                    job.setStatus(HistoryImportStatus.WAITING_FOR_SETUP); job.setReason("NO_HISTORY_SOURCE");
                    job.setMessage("Configure an enabled history source");
                } else if (!state.ready() && job.getStatus() == HistoryImportStatus.COMPLETE) {
                    job.setGeneration(job.getGeneration() + 1); job.setWorkStart(from); job.setAttempts(0);
                    job.setStatus(HistoryImportStatus.WAITING_FOR_IMPORT); job.setCompletedAt(null);
                    job.setReason(null); job.setMessage("Waiting for missing history import");
                }
            }
            return response(job);
        });
    }
    private String blocker(GameMode mode) {
        if (mode.getScope() != GameScope.MULTI_STATE && mode.getJurisdiction() == null) return "MISSING_JURISDICTION";
        if (mode.getRules() == null) return "MISSING_RULES";
        if (mode.getRules().getFormatStartDate() == null) return "MISSING_RULE_START_DATE";
        if (schedules.slots(mode).stream().allMatch(slot -> slot.drawDays().isEmpty())) return "MISSING_DRAW_SCHEDULE";
        return null;
    }
    private boolean hasSource(GameMode mode) {
        return sources.findByGameModeId(mode.getId(), org.springframework.data.domain.Pageable.unpaged())
                .stream().anyMatch(source -> source.isEnabled() && source.isDrawHistory()
                && Objects.equals(source.getGameModeId(), mode.getId())
                && (mode.getScope() == GameScope.MULTI_STATE || "MULTI".equalsIgnoreCase(source.getStateCode())
                    || mode.getJurisdiction() != null && mode.getJurisdiction().getCode().equalsIgnoreCase(source.getStateCode())));
    }
    public static boolean running(HistoryImportJob job) {
        return job.getStatus() == HistoryImportStatus.IMPORTING && job.getLeaseUntil() != null
                && job.getLeaseUntil().isAfter(Instant.now());
    }
    public Plan claim(Long id) {
        return transaction(tx -> {
            GameMode mode = games.findLockedById(id).orElse(null);
            if (mode == null || mode.getLifecycle() != GameLifecycle.ACTIVE) return null;
            HistoryImportJob job = jobs.findLocked(id).orElse(null);
            if (job == null || running(job) || job.getRetryAt() != null && job.getRetryAt().isAfter(Instant.now())
                    || !Set.of(HistoryImportStatus.WAITING_FOR_IMPORT, HistoryImportStatus.RETRY_WAIT, HistoryImportStatus.IMPORTING).contains(job.getStatus())) return null;
            if (!matches(mode, job)) return null;
            if (job.getAttempts() >= Math.max(1, maxAttempts)) {
                job.setStatus(HistoryImportStatus.INCOMPLETE); job.setReason("ATTEMPT_LIMIT_REACHED");
                job.setMessage("History import was interrupted repeatedly; retry manually");
                job.setLeaseToken(null); job.setLeaseUntil(null); job.setRetryAt(null);
                return null;
            }
            var missing = coverage.coverage(mode, job.getWorkStart(), job.getRangeEnd(), null).missing();
            String token = UUID.randomUUID().toString();
            if (!GameDataLease.acquire(mode, token)) return null;
            job.setLeaseToken(token); job.setLeaseUntil(Instant.now().plusSeconds(120)); job.setAttempts(job.getAttempts() + 1);
            job.setLastAttemptAt(Instant.now()); job.setStatus(HistoryImportStatus.IMPORTING); job.setMessage("Importing draw history");
            job.setUpdatedAt(Instant.now());
            LocalDate from = missing.isEmpty() ? null : missing.get(0).date();
            LocalDate to = missing.isEmpty() ? null : missing.get(missing.size() - 1).date();
            return new Plan(id, mode.getFormatVersion(), job.getGeneration(), token,
                    mode.getScope() == GameScope.MULTI_STATE ? "MULTI" : mode.getJurisdiction().getCode(), from, to);
        });
    }
    public HistoryImportJob lease(GameMode mode, Plan plan) {
        HistoryImportJob job = jobs.findLocked(plan.gameModeId()).orElseThrow(HistoryImportLeaseLostException::new);
        if (!Objects.equals(job.getLeaseToken(), plan.token()) || job.getGeneration() != plan.generation()
                || job.getFormatVersion() != plan.formatVersion() || !matches(mode, job)
                || !Objects.equals(mode.getDataLeaseToken(), plan.token())) throw new HistoryImportLeaseLostException();
        return job;
    }
    private boolean matches(GameMode mode, HistoryImportJob job) {
        return mode.getLifecycle() == GameLifecycle.ACTIVE && mode.getFormatVersion() == job.getFormatVersion()
                && mode.getRules() != null && Objects.equals(mode.getRules().getFormatStartDate(), job.getRangeStart())
                && Objects.equals(coverage.fingerprint(mode), job.getCalendarFingerprint());
    }
    public void heartbeat(Plan plan) {
        transaction(tx -> {
            GameMode mode = games.findLockedById(plan.gameModeId()).orElseThrow(HistoryImportLeaseLostException::new);
            HistoryImportJob job = lease(mode, plan);
            GameDataLease.renew(mode, plan.token()); job.setLeaseUntil(Instant.now().plusSeconds(120));
            return null;
        });
    }
    public void finish(Plan plan, boolean retryable, String reason, String message, Map<String, Object> details, int maxAttempts) {
        transaction(tx -> {
            GameMode mode = games.findLockedById(plan.gameModeId()).orElseThrow(HistoryImportLeaseLostException::new);
            HistoryImportJob job = lease(mode, plan);
            var state = coverage.coverage(mode, job.getRangeStart(), job.getRangeEnd(), null);
            job.setExpectedDraws(state.expected()); job.setAvailableDraws(state.available()); job.setMissingDraws(state.missing().size());
            Map<String, Object> report = new LinkedHashMap<>(details);
            report.put("missingDrawSample", state.sample());
            job.setDetailsJson(mapper.writeValueAsString(report));
            boolean complete = state.ready() && !job.isDerivedStateDirty();
            job.setStatus(complete ? HistoryImportStatus.COMPLETE
                    : retryable && job.getAttempts() < maxAttempts ? HistoryImportStatus.RETRY_WAIT : HistoryImportStatus.INCOMPLETE);
            job.setReason(complete ? null : reason); job.setMessage(complete ? "Draw history coverage is complete" : message);
            job.setRetryAt(job.getStatus() == HistoryImportStatus.RETRY_WAIT
                    ? Instant.now().plusSeconds(job.getAttempts() == 1 ? 60 : 300) : null);
            job.setCompletedAt(complete ? Instant.now() : null);
            job.setLeaseToken(null); job.setLeaseUntil(null); job.setUpdatedAt(Instant.now());
            GameDataLease.release(mode, plan.token());
            return null;
        });
    }
    public HistoryImportResponse peek(Long id) { return jobs.findById(id).map(this::response).orElse(null); }
    private HistoryImportResponse response(HistoryImportJob job) {
        Map<String, Object> details = job.getDetailsJson() == null ? Map.of()
                : mapper.readValue(job.getDetailsJson(), new TypeReference<Map<String, Object>>() {});
        return new HistoryImportResponse(job.getGameModeId(), job.getFormatVersion(), job.getStatus(), job.getRangeStart(), job.getRangeEnd(),
                job.getExpectedDraws(), job.getAvailableDraws(), job.getMissingDraws(), job.getInsertedDraws(), job.getAttempts(),
                job.getRetryAt(), job.getReason(), job.getMessage(), details,
                job.getStatus() == HistoryImportStatus.INCOMPLETE);
    }
    public Map<String, Object> readiness(Long id, LocalDate requestedStart, LocalDate requestedEnd, String selectedSlot, int latestCount) {
        HistoryImportResponse previous = peek(id);
        HistoryImportResponse queued = queue(id, null, previous == null ? null : previous.endDate(), false);
        return transaction(tx -> {
            GameMode mode = games.findById(id).orElseThrow(() -> new NotFoundException("GameMode not found"));
            if (mode.getRules() == null || mode.getRules().getFormatStartDate() == null)
                return Map.of("ready", false, "import", queued);
            String slot = selectedSlot == null || selectedSlot.isBlank() ? null : schedules.resolveSlot(mode, selectedSlot);
            LocalDate start = requestedStart == null || requestedStart.isBefore(mode.getRules().getFormatStartDate())
                    ? mode.getRules().getFormatStartDate() : requestedStart;
            LocalDate end = requestedEnd == null || requestedEnd.isAfter(coverage.latestCompleted(mode))
                    ? coverage.latestCompleted(mode) : requestedEnd;
            if (latestCount > 0) {
                var expected = coverage.expected(mode, start.isAfter(end.minusDays(90)) ? start : end.minusDays(90), end, slot);
                if (!expected.isEmpty()) start = expected.get(Math.max(0, expected.size() - latestCount)).date();
            }
            var found = coverage.coverage(mode, start, end, slot);
            Map<String, Object> result = new LinkedHashMap<>();
            var job = jobs.findById(id).orElseThrow();
            var updates = synchronizationJobs.findPublicationStates(id, mode.getFormatVersion(), SynchronizationJob.Kind.PUBLICATION,
                    org.springframework.data.domain.PageRequest.of(0, 100));
            boolean dirty = job.isDerivedStateDirty() || synchronizationJobs.existsByGameModeIdAndFormatVersionAndDerivedStateDirtyTrueAndStatusNot(
                    id, mode.getFormatVersion(), SynchronizationJob.Status.CANCELLED);
            result.put("ready", found.ready() && !dirty); result.put("drawsReady", found.ready());
            result.put("statisticsUpdating", dirty);
            result.put("startDate", start); result.put("endDate", end);
            result.put("expectedDraws", found.expected()); result.put("availableDraws", found.available());
            result.put("missingDrawCount", found.missing().size()); result.put("missingDrawSample", found.sample());
            result.put("import", peek(id));
            result.put("publicationChecks", updates.stream()
                    .map(update -> {
                        Map<String, Object> status = new LinkedHashMap<>();
                        status.put("drawDate", update.getStartDate()); status.put("drawSlot", update.getDrawSlot());
                        status.put("capability", update.getCapability()); status.put("status", update.getStatus());
                        status.put("nextAttemptAt", update.getNextAttemptAt()); status.put("deadline", update.getDeadline());
                        status.put("message", update.getMessage()); return status;
                    }).toList());
            return result;
        });
    }
    public void requireTierReady(Long id) {
        LocalDate[] range = transaction(tx -> {
            GameMode mode = games.findById(id).orElseThrow(() -> new NotFoundException("GameMode not found"));
            return new LocalDate[] {mode.getTierRangeStartDate(), mode.getTierRangeEndDate()};
        });
        requireTierReady(id, range[0], range[1], null);
    }
    public void requireTierReady(Long id, LocalDate start, LocalDate end, String slot) {
        requireReady(id, start, end, slot, 0);
    }
    public void requireReady(Long id, LocalDate start, LocalDate end, String slot, int latestCount) {
        Map<String, Object> result = readiness(id, start, end, slot, latestCount);
        if (!Boolean.TRUE.equals(result.get("ready"))) throw new HistoryImportNotReadyException(result);
    }
}
