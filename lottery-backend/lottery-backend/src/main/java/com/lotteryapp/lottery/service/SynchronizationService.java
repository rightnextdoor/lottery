package com.lotteryapp.lottery.service;

import com.lotteryapp.common.exception.*;
import com.lotteryapp.lottery.domain.gamemode.*;
import com.lotteryapp.lottery.domain.history.*;
import com.lotteryapp.lottery.domain.history.SynchronizationJob.*;
import com.lotteryapp.lottery.domain.source.*;
import com.lotteryapp.lottery.dto.draw.request.RecheckOfficialDataRequest;
import com.lotteryapp.lottery.dto.draw.response.SynchronizationResponse;
import com.lotteryapp.lottery.ingestion.model.IngestionResult;
import com.lotteryapp.lottery.repository.*;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.*;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.function.Function;

@Service @RequiredArgsConstructor
public class SynchronizationService {
    private final GameModeRepository games;
    private final SynchronizationJobRepository jobs;
    private final DrawResultRepository draws;
    private final SourceRepository sources;
    private final HistoryImportJobRepository imports;
    private final DrawScheduleService schedules;
    private final HistoryCoverageService coverage;
    private final RuleChangeService rules;
    private final PlatformTransactionManager transactions;
    private final JsonMapper mapper = JsonMapper.builder().build();
    @Value("${lottery.synchronization.retryWindowDays:3}") private int retryWindowDays;
    @Value("${lottery.synchronization.retryIntervalSeconds:3600}") private long retryIntervalSeconds;

    public record Plan(String id, Long gameModeId, long formatVersion, String token, Kind kind,
            SourceCapability capability, String stateCode, LocalDate start, LocalDate end, String slot, boolean recoverOnly) {}

    private <T> T transaction(Function<org.springframework.transaction.TransactionStatus, T> work) {
        TransactionTemplate tx = new TransactionTemplate(transactions);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return tx.execute(work::apply);
    }

    public void discover(Long id) { transaction(tx -> { discoverLocked(rules.activateDueForGame(id)); return null; }); }

    private void discoverLocked(GameMode mode) {
        jobs.cancelObsolete(mode.getId(), mode.getFormatVersion(), mode.getLifecycle() != GameLifecycle.ACTIVE,
                Status.CANCELLED, Status.COMPLETE);
        if (mode.getLifecycle() != GameLifecycle.ACTIVE || mode.getRules() == null
                || mode.getRules().getFormatStartDate() == null) return;
        Instant now = Instant.now();
        int days = Math.max(1, Math.min(14, retryWindowDays));
        LocalDate start = LocalDate.now(RuleChangeService.zoneFor(mode)).minusDays(days + 1L);
        if (start.isBefore(mode.getRules().getFormatStartDate())) start = mode.getRules().getFormatStartDate();
        LocalDate end = coverage.latestCompleted(mode);
        Set<SourceCapability> supported = supported(mode);
        List<DrawScheduleService.ScheduledDraw> due = new ArrayList<>(schedules.between(mode, start, end));
        var latest = schedules.latestExpected(mode);
        if (latest != null && !latest.drawDate().isBefore(mode.getRules().getFormatStartDate())
                && due.stream().noneMatch(draw -> draw.drawDate().equals(latest.drawDate()) && draw.drawSlot().equals(latest.drawSlot()))) due.add(latest);
        for (var draw : due) {
            if (!schedules.hasOccurred(draw)) continue;
            Instant drawnAt = draw.drawAt() == null ? draw.drawDate().plusDays(1)
                    .atStartOfDay(ZoneId.of(draw.drawTimeZoneId())).toInstant() : draw.drawAt();
            for (SourceCapability capability : List.of(SourceCapability.DRAW_BY_DATE, SourceCapability.JACKPOT_AMOUNT,
                    SourceCapability.CASH_VALUE, SourceCapability.DRAW_TIME, SourceCapability.TIME_ZONE)) {
                if (capability != SourceCapability.DRAW_BY_DATE && !supported.contains(capability)) continue;
                String key = key("PUBLICATION", mode.getId(), mode.getFormatVersion(), draw.drawDate(), draw.drawSlot(), capability);
                if (jobs.existsById(key)) continue;
                SynchronizationJob job = new SynchronizationJob(); job.setId(key); job.setGameModeId(mode.getId());
                job.setFormatVersion(mode.getFormatVersion()); job.setKind(Kind.PUBLICATION); job.setCapability(capability);
                job.setStartDate(draw.drawDate()); job.setEndDate(draw.drawDate()); job.setDrawSlot(draw.drawSlot());
                job.setDrawAt(drawnAt); job.setDeadline(drawnAt.plus(Duration.ofDays(days)));
                boolean present = capability == SourceCapability.DRAW_BY_DATE && stored(mode, job)
                        || capability == SourceCapability.DRAW_TIME && draw.drawTimeLocal() != null
                        || capability == SourceCapability.TIME_ZONE && draw.drawTimeZoneId() != null;
                job.setStatus(present ? Status.COMPLETE : now.isBefore(job.getDeadline()) ? Status.WAITING : Status.EXPIRED);
                job.setMessage(present ? "Required data is already stored" : job.getStatus() == Status.EXPIRED
                        ? "Publication retry window expired; check manually for updates" : "Waiting for publication check");
                job.setNextAttemptAt(present || job.getStatus() == Status.EXPIRED ? null : now);
                if (present) job.setCompletedAt(now);
                jobs.save(job);
            }
        }
        updateFreshness(mode);
    }

    private void updateFreshness(GameMode mode) {
        var latest = schedules.latestExpected(mode);
        boolean current = latest == null || latest.drawDate().isBefore(mode.getRules().getFormatStartDate())
                || draws.findByGameModeIdAndDrawDateAndDrawSlot(mode.getId(), latest.drawDate(), latest.drawSlot())
                .filter(draw -> draw.getFormatVersion() == mode.getFormatVersion()).isPresent();
        mode.setStatus(current ? GameModeStatus.UP_TO_DATE : GameModeStatus.OUT_OF_DATE);
        var next = schedules.next(mode); mode.setNextDrawDate(next == null ? null : next.drawDate());
    }

    private Set<SourceCapability> supported(GameMode mode) {
        Set<SourceCapability> result = EnumSet.noneOf(SourceCapability.class);
        for (Source source : sources.findByGameModeIdAndEnabled(mode.getId(), true, org.springframework.data.domain.Pageable.unpaged())) {
            if (source.isSupportsJackpotAmount()) result.add(SourceCapability.JACKPOT_AMOUNT);
            if (source.isSupportsCashValue()) result.add(SourceCapability.CASH_VALUE);
            if (source.isSupportsDrawTime()) result.add(SourceCapability.DRAW_TIME);
            if (source.isSupportsDrawTimeZone()) result.add(SourceCapability.TIME_ZONE);
        }
        return result;
    }

    public List<SynchronizationResponse> status(Long id) {
        return transaction(tx -> {
            games.findById(id).orElseThrow(() -> new NotFoundException("GameMode not found"));
            return jobs.findByGameModeIdOrderByStartDateDesc(id).stream().map(this::response).toList();
        });
    }

    public List<SynchronizationResponse> checkNow(Long id) {
        return transaction(tx -> {
            GameMode mode = rules.activateDueForGame(id); mode.requireAvailable(); discoverLocked(mode);
            for (var job : jobs.findByGameModeIdOrderByStartDateDesc(id)) {
                if (job.getKind() != Kind.PUBLICATION || job.getFormatVersion() != mode.getFormatVersion()
                        || job.getStatus() == Status.COMPLETE || job.getStatus() == Status.CANCELLED || running(job)) continue;
                job.setStatus(Status.WAITING); job.setNextAttemptAt(Instant.now()); job.setManualAttempt(true);
                job.setMessage("Manual publication check queued");
            }
            return jobs.findByGameModeIdOrderByStartDateDesc(id).stream().map(this::response).toList();
        });
    }

    public SynchronizationResponse recheck(RecheckOfficialDataRequest request) {
        return transaction(tx -> {
            GameMode mode = rules.activateDueForGame(request.gameModeId()); mode.requireAvailable();
            if (mode.getRules() == null || mode.getRules().getFormatStartDate() == null)
                throw new BadRequestException("Active rules and their start date are required");
            if (request.startDate().isAfter(request.endDate())) throw new BadRequestException("Start date must not follow end date");
            LocalDate start = request.startDate().isBefore(mode.getRules().getFormatStartDate())
                    ? mode.getRules().getFormatStartDate() : request.startDate();
            LocalDate end = request.endDate().isAfter(coverage.latestCompleted(mode)) ? coverage.latestCompleted(mode) : request.endDate();
            if (end.isBefore(start)) throw new BadRequestException("Requested range has no completed draws in the active format");
            if (java.time.temporal.ChronoUnit.DAYS.between(start, end) > 36_600) throw new BadRequestException("Recheck range exceeds 100 years");
            String slot = request.drawSlot() == null || request.drawSlot().isBlank() ? null : schedules.resolveSlot(mode, request.drawSlot());
            String key = key("RECHECK", mode.getId(), mode.getFormatVersion(), start, end, slot);
            var existing = jobs.findLocked(key);
            if (existing.isPresent() && (running(existing.get()) || existing.get().getStatus() == Status.WAITING
                    || !Boolean.TRUE.equals(request.retry()))) return response(existing.get());
            SynchronizationJob job = existing.orElseGet(SynchronizationJob::new);
            job.setId(key); job.setGameModeId(mode.getId()); job.setFormatVersion(mode.getFormatVersion());
            job.setKind(Kind.RECHECK); job.setCapability(SourceCapability.DRAW_HISTORY); job.setDrawSlot(slot);
            job.setStartDate(start); job.setEndDate(end); job.setRequestedStartDate(request.startDate()); job.setRequestedEndDate(request.endDate());
            job.setStatus(Status.WAITING); job.setNextAttemptAt(Instant.now()); job.setManualAttempt(true);
            job.setLeaseToken(null); job.setLeaseUntil(null); job.setCompletedAt(null); job.setDetailsJson(null);
            job.setAttempts(0); job.setAdded(0); job.setCorrected(0); job.setUnchanged(0); job.setConflicted(0);
            job.setFailed(0); job.setUnresolved(0); job.setMessage("Official data recheck queued");
            return response(jobs.save(job));
        });
    }

    public Plan claim(String id) {
        var snapshot = jobs.findById(id).orElse(null);
        if (snapshot == null) return null;
        return transaction(tx -> {
            GameMode mode = rules.activateDueForGame(snapshot.getGameModeId());
            SynchronizationJob job = jobs.findLocked(id).orElse(null);
            if (job == null || running(job) || !Set.of(Status.WAITING, Status.WAITING_PUBLICATION, Status.RUNNING).contains(job.getStatus())) return null;
            if (!matches(mode, job)) { cancel(job); return null; }
            if (job.getNextAttemptAt() != null && job.getNextAttemptAt().isAfter(Instant.now())) return null;
            if (job.getKind() == Kind.PUBLICATION && !job.isManualAttempt() && !Instant.now().isBefore(job.getDeadline())) {
                if (!job.isDerivedStateDirty()) {
                    GameDataLease.release(mode, job.getLeaseToken());
                    job.setStatus(Status.EXPIRED); job.setNextAttemptAt(null); job.setLeaseToken(null); job.setLeaseUntil(null);
                    job.setMessage("Publication retry window expired"); return null;
                }
            }
            if (job.getKind() == Kind.PUBLICATION && job.getCapability() == SourceCapability.DRAW_BY_DATE && stored(mode, job)
                    && !job.isDerivedStateDirty()) {
                GameDataLease.release(mode, job.getLeaseToken()); job.setLeaseToken(null); job.setLeaseUntil(null);
                complete(job, "Required draw is already stored"); return null;
            }
            var initial = imports.findById(mode.getId()).orElse(null);
            if (initial != null && initial.getFormatVersion() == mode.getFormatVersion()
                    && Set.of(HistoryImportStatus.WAITING_FOR_IMPORT, HistoryImportStatus.IMPORTING, HistoryImportStatus.RETRY_WAIT)
                    .contains(initial.getStatus())) return null;
            String token = UUID.randomUUID().toString();
            if (!GameDataLease.acquire(mode, token)) return null;
            job.setLeaseToken(token); job.setLeaseUntil(Instant.now().plusSeconds(120)); job.setStatus(Status.RUNNING);
            job.setAttempts(job.getAttempts() + 1); job.setLastAttemptAt(Instant.now()); job.setMessage("Checking official sources");
            SourceCapability lookup = job.getCapability();
            if (lookup == SourceCapability.DRAW_BY_DATE && sources.findByGameModeIdAndEnabled(mode.getId(), true,
                    org.springframework.data.domain.Pageable.unpaged()).stream().noneMatch(source -> source.isDrawByDate() || source.isDrawHistory()))
                lookup = SourceCapability.DRAW_LATEST;
            boolean recoverOnly = job.getKind() == Kind.PUBLICATION && !job.isManualAttempt()
                    && !Instant.now().isBefore(job.getDeadline());
            return new Plan(id, mode.getId(), mode.getFormatVersion(), token, job.getKind(), lookup,
                    mode.getScope() == GameScope.MULTI_STATE ? "MULTI" : mode.getJurisdiction().getCode(),
                    job.getStartDate(), job.getEndDate(), job.getDrawSlot(), recoverOnly);
        });
    }

    private boolean matches(GameMode mode, SynchronizationJob job) {
        return mode.getLifecycle() == GameLifecycle.ACTIVE && mode.getFormatVersion() == job.getFormatVersion()
                && mode.getRules() != null && mode.getRules().getFormatStartDate() != null
                && !job.getStartDate().isBefore(mode.getRules().getFormatStartDate());
    }

    private boolean stored(GameMode mode, SynchronizationJob job) {
        return draws.findByGameModeIdAndDrawDateAndDrawSlot(mode.getId(), job.getStartDate(), job.getDrawSlot())
                .filter(draw -> draw.getFormatVersion() == mode.getFormatVersion()).isPresent();
    }

    public static boolean running(SynchronizationJob job) {
        return job.getStatus() == Status.RUNNING && job.getLeaseUntil() != null && job.getLeaseUntil().isAfter(Instant.now());
    }

    public SynchronizationJob lease(GameMode mode, Plan plan) {
        SynchronizationJob job = jobs.findLocked(plan.id()).orElseThrow(HistoryImportLeaseLostException::new);
        if (!Objects.equals(job.getLeaseToken(), plan.token()) || !Objects.equals(mode.getDataLeaseToken(), plan.token())
                || !matches(mode, job)) throw new HistoryImportLeaseLostException();
        return job;
    }

    public void heartbeat(Plan plan) {
        transaction(tx -> {
            GameMode mode = games.findLockedById(plan.gameModeId()).orElseThrow(HistoryImportLeaseLostException::new);
            SynchronizationJob job = lease(mode, plan); GameDataLease.renew(mode, plan.token());
            job.setLeaseUntil(Instant.now().plusSeconds(120)); return null;
        });
    }

    public void recordFailure(Plan plan, String message) {
        transaction(tx -> {
            GameMode mode = games.findLockedById(plan.gameModeId()).orElseThrow(HistoryImportLeaseLostException::new);
            var job = lease(mode, plan); job.setFailed(job.getFailed() + 1);
            String brief = message.substring(0, Math.min(1900, message.length())); job.setMessage(brief);
            Map<String, Object> details = readDetails(job);
            @SuppressWarnings("unchecked") List<String> failures = new ArrayList<>((List<String>) details.getOrDefault("saveFailures", List.of()));
            if (failures.size() < 20) failures.add(brief);
            details.put("saveFailures", failures); job.setDetailsJson(mapper.writeValueAsString(details)); return null;
        });
    }

    public boolean applyMetadata(GameMode mode, SynchronizationJob job, IngestionResult result) {
        String key = switch (job.getCapability()) {
            case JACKPOT_AMOUNT -> "jackpotAmount"; case CASH_VALUE -> "cashValue";
            case DRAW_TIME -> "drawTimeLocal"; case TIME_ZONE -> "drawTimeZoneId";
            default -> throw new IllegalStateException("Not a metadata job");
        };
        Object value = result.metadata().get(key);
        if (value == null) return false;
        if (job.getCapability() == SourceCapability.JACKPOT_AMOUNT || job.getCapability() == SourceCapability.CASH_VALUE) {
            BigDecimal amount;
            try { amount = new BigDecimal(value.toString()); } catch (NumberFormatException invalid) { return false; }
            if (amount.signum() < 0) return false;
            Object next = result.metadata().get("nextDrawDate");
            LocalDate evidence;
            try { evidence = next == null ? null : LocalDate.parse(next.toString()); } catch (DateTimeException invalid) { evidence = null; }
            var latest = schedules.latestExpected(mode);
            boolean mostRecent = latest != null && job.getStartDate().equals(latest.drawDate()) && job.getDrawSlot().equals(latest.drawSlot());
            // Undated estimates may be displayed, but do not prove that a post-draw update was published.
            boolean verified = evidence != null && evidence.isAfter(job.getEndDate());
            if (!mostRecent) return false;
            Instant previous = job.getCapability() == SourceCapability.JACKPOT_AMOUNT
                    ? mode.getJackpotUpdatedAfterDrawAt() : mode.getCashUpdatedAfterDrawAt();
            if (previous != null && previous.isAfter(job.getDrawAt())) return false;
            if (job.getCapability() == SourceCapability.JACKPOT_AMOUNT) {
                mode.setLatestJackpotAmount(amount); if (verified) mode.setJackpotUpdatedAfterDrawAt(job.getDrawAt());
            } else {
                mode.setLatestCashValue(amount); if (verified) mode.setCashUpdatedAfterDrawAt(job.getDrawAt());
            }
            return verified;
        }
        var configured = schedules.slots(mode).stream().filter(slot -> slot.slotKey().equals(job.getDrawSlot())).findFirst().orElse(null);
        if (configured == null) return false;
        LocalTime time = configured.drawTimeLocal(); String zone = configured.drawTimeZoneId();
        try {
            if (time == null && result.metadata().get("drawTimeLocal") != null) time = LocalTime.parse(result.metadata().get("drawTimeLocal").toString());
            if (zone == null && result.metadata().get("drawTimeZoneId") != null) zone = ZoneId.of(result.metadata().get("drawTimeZoneId").toString()).getId();
        } catch (DateTimeException invalid) { return false; }
        if (time == null || zone == null) return false;
        if (mode.getDrawTimeSlots().isEmpty() || mode.getDrawTimeSlots().size() == 1) {
            mode.setDrawTimeLocal(time); mode.setDrawTimeZoneId(zone);
        }
        for (var slot : mode.getDrawTimeSlots()) if (slot.getSlotKey().equals(job.getDrawSlot())) {
            slot.setDrawTimeLocal(time); slot.setDrawTimeZoneId(zone);
        }
        return true;
    }

    public void finish(Plan plan, IngestionResult result, String error) {
        transaction(tx -> {
            GameMode mode = games.findLockedById(plan.gameModeId()).orElseThrow(HistoryImportLeaseLostException::new);
            SynchronizationJob job = lease(mode, plan);
            Map<String, Object> details = readDetails(job);
            if (result != null) {
                details.put("sourceReports", result.reports()); job.setUnresolved(result.unresolved().size());
                details.put("retrievalComplete", result.complete());
                if (job.getKind() == Kind.PUBLICATION && job.getCapability() != SourceCapability.DRAW_BY_DATE) {
                    Map<String, Object> metadata = new LinkedHashMap<>(result.metadata()); metadata.remove("ingestion");
                    details.put("retrievedMetadata", metadata);
                }
            }
            if (error != null) details.put("error", error);
            boolean ready;
            if (job.getKind() == Kind.RECHECK) {
                var found = coverage.coverage(mode, job.getStartDate(), job.getEndDate(), job.getDrawSlot());
                details.put("missingDrawSample", found.sample()); details.put("missingDrawCount", found.missing().size());
                ready = error == null && result != null && result.complete() && result.unresolved().isEmpty()
                        && job.getFailed() == 0 && !job.isDerivedStateDirty();
            } else if (job.getCapability() == SourceCapability.DRAW_BY_DATE) ready = stored(mode, job) && !job.isDerivedStateDirty();
            else ready = error == null && result != null && applyMetadata(mode, job, result);
            job.setDetailsJson(mapper.writeValueAsString(details));
            if (ready) complete(job, job.getConflicted() > 0 ? "Official data checked; manual conflicts require review" : "Official data is up to date");
            else if (job.getKind() == Kind.RECHECK) {
                job.setStatus(Status.INCOMPLETE); job.setNextAttemptAt(null);
                job.setMessage(error == null ? "Recheck incomplete; available stored data was preserved. Retry manually" : error);
            } else if (result != null && result.reports().isEmpty()) {
                job.setStatus(Status.INCOMPLETE); job.setNextAttemptAt(null);
                job.setMessage("Configure an enabled source for this capability, then check for updates");
            } else if (!Instant.now().isBefore(job.getDeadline())) {
                job.setStatus(Status.EXPIRED); job.setNextAttemptAt(null);
                job.setMessage("Publication window expired; outstanding data remains unavailable");
            } else {
                job.setStatus(Status.WAITING_PUBLICATION);
                Instant next = Instant.now().plusSeconds(Math.max(60, retryIntervalSeconds));
                job.setNextAttemptAt(next.isAfter(job.getDeadline()) ? job.getDeadline() : next);
                job.setMessage(error == null ? "Required data is not yet published or its date could not be verified" : error);
            }
            job.setManualAttempt(false); job.setLeaseToken(null); job.setLeaseUntil(null);
            updateFreshness(mode); GameDataLease.release(mode, plan.token()); return null;
        });
    }

    private void complete(SynchronizationJob job, String message) {
        job.setStatus(Status.COMPLETE); job.setMessage(message); job.setCompletedAt(Instant.now()); job.setNextAttemptAt(null);
    }
    private void cancel(SynchronizationJob job) {
        job.setStatus(Status.CANCELLED); job.setMessage("Game or rule format changed"); job.setNextAttemptAt(null);
    }
    private String key(Object... values) {
        try { return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                .digest(Arrays.toString(values).getBytes(java.nio.charset.StandardCharsets.UTF_8))); }
        catch (java.security.NoSuchAlgorithmException error) { throw new IllegalStateException(error); }
    }
    private SynchronizationResponse response(SynchronizationJob job) {
        Map<String, Object> details = readDetails(job);
        return new SynchronizationResponse(job.getId(), job.getGameModeId(), job.getFormatVersion(), job.getKind(), job.getStatus(),
                job.getCapability(), job.getRequestedStartDate(), job.getRequestedEndDate(), job.getStartDate(), job.getEndDate(),
                job.getDrawSlot(), job.getDrawAt(), job.getDeadline(), job.getNextAttemptAt(), job.getLastAttemptAt(), job.getAttempts(),
                job.getAdded(), job.getCorrected(), job.getUnchanged(), job.getConflicted(), job.getFailed(), job.getUnresolved(),
                job.getMessage(), details, Set.of(Status.INCOMPLETE, Status.EXPIRED).contains(job.getStatus()));
    }
    private Map<String, Object> readDetails(SynchronizationJob job) {
        return job.getDetailsJson() == null ? new LinkedHashMap<>()
                : mapper.readValue(job.getDetailsJson(), new TypeReference<LinkedHashMap<String, Object>>() {});
    }
}
