package com.lotteryapp.lottery.service;

import com.lotteryapp.common.exception.*;
import com.lotteryapp.lottery.domain.gamemode.*;
import com.lotteryapp.lottery.domain.numbers.*;
import com.lotteryapp.lottery.domain.numbers.tier.*;
import com.lotteryapp.lottery.dto.tier.request.TierAnalysisRequest;
import com.lotteryapp.lottery.dto.tier.response.WinningTierResponse;
import com.lotteryapp.lottery.repository.*;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;
import java.time.*;
import java.util.*;

@Service @RequiredArgsConstructor
public class TierAnalysisCoordinator {
    public static final int CALCULATION_VERSION = 1;
    public static final int BATCH_SIZE = 50;
    private final GameModeRepository games;
    private final TierAnalysisRepository analyses;
    private final DrawTierSnapshotRepository snapshots;
    private final TierCombinationStatsRepository statistics;
    private final TierAssignmentSettingsRepository settings;
    private final TierCombinationRepository combinations;
    private final DrawResultRepository draws;
    private final HistoryCoverageService coverage;
    private final DrawScheduleService schedules;
    private final EntityManager entityManager;
    private final TierAnalysisInvalidationService invalidation;
    private final JsonMapper mapper = JsonMapper.builder().build();

    public record Range(Long gameModeId, long formatVersion, LocalDate start, LocalDate end, String slot) {}

    @Transactional(readOnly = true)
    public Range resolve(TierAnalysisRequest request) {
        var game = games.findById(request.getGameModeId()).orElseThrow(() -> new NotFoundException("GameMode not found"));
        if (game.getLifecycle() != GameLifecycle.ACTIVE) throw new BadRequestException("Game is no longer active");
        var rules = game.getRules();
        if (rules == null || rules.getFormatStartDate() == null)
            throw new BadRequestException("An active rule start date is required for tier analysis");
        String slot = schedules.resolveSlot(game, request.getDrawSlot());
        LocalDate today = LocalDate.now(RuleChangeService.zoneFor(game));
        if (request.getStartDate() != null && request.getStartDate().isAfter(today)
                || request.getEndDate() != null && request.getEndDate().isAfter(today))
            throw new BadRequestException("Tier dates cannot be in the future");
        LocalDate start = request.getStartDate() == null || request.getStartDate().isBefore(rules.getFormatStartDate())
                ? rules.getFormatStartDate() : request.getStartDate();
        LocalDate latestCompleted = coverage.latestCompleted(game);
        LocalDate end = request.getEndDate();
        if (end == null) {
            end = draws.latestTierDrawDate(game.getId(), game.getFormatVersion(), slot, latestCompleted);
            if (end == null || end.isBefore(start)) end = latestCompleted.isBefore(start) ? start : latestCompleted;
        } else {
            if (end.isBefore(start)) throw new BadRequestException("endDate must be on or after the effective start date");
            if (end.isAfter(latestCompleted)) end = latestCompleted.isBefore(start) ? start : latestCompleted;
        }
        if (end.isBefore(start)) throw new BadRequestException("Selected range is after the latest completed drawing");
        coverage.expected(game, start, end, slot);
        return new Range(game.getId(), game.getFormatVersion(), start, end, slot);
    }

    @Transactional
    public String prepare(Range range) {
        var game = games.findLockedById(range.gameModeId()).orElseThrow(() -> new NotFoundException("GameMode not found"));
        if (game.getFormatVersion() != range.formatVersion()) throw new BadRequestException("Rules changed; request the analysis again");
        var configured = settings.findById(game.getId()).orElse(null);
        long revision = configured == null ? 0 : configured.getRevision();
        String key = TierAnalysisIdentity.key(game.getId(), game.getFormatVersion(), range.slot(), range.start(),
                revision, CALCULATION_VERSION);
        var analysis = analyses.findLockedById(key).orElse(null);
        if (analysis == null) {
            var rules = game.getRules();
            validateSize(rules.getWhiteMin(), rules.getWhiteMax());
            if (rules.getRedPickCount() != null && rules.getRedPickCount() > 0)
                validateSize(rules.getRedMin(), rules.getRedMax());
            analysis = new TierAnalysis();
            analysis.setId(key); analysis.setGameModeId(game.getId()); analysis.setFormatVersion(game.getFormatVersion());
            analysis.setSettingsRevision(revision); analysis.setCalculationVersion(CALCULATION_VERSION);
            analysis.setDrawSlot(range.slot()); analysis.setStartDate(range.start()); analysis.setEndDate(range.end());
            var cutoffs = configured == null ? TierCutoffs.defaultCutoffs()
                    : new TierCutoffs(configured.getHotPercent(), configured.getMidPercent());
            analysis.setHotPercent(cutoffs.hotPct()); analysis.setMidPercent(cutoffs.midPct());
            analysis.setWhiteMin(rules.getWhiteMin()); analysis.setWhiteMax(rules.getWhiteMax());
            analysis.setWhitePickCount(rules.getWhitePickCount()); analysis.setWhiteAllowRepeats(Boolean.TRUE.equals(rules.getWhiteAllowRepeats()));
            analysis.setRedMin(rules.getRedMin()); analysis.setRedMax(rules.getRedMax());
            analysis.setRedPickCount(rules.getRedPickCount() == null ? 0 : rules.getRedPickCount());
            analysis.setRedAllowRepeats(Boolean.TRUE.equals(rules.getRedAllowRepeats()));
            analysis.setCalendarFingerprint(coverage.fingerprint(game));
            reset(analysis, game.getTierInputRevision());
            entityManager.persist(analysis);
        } else {
            String calendar = coverage.fingerprint(game);
            if (analysis.getInputRevision() != game.getTierInputRevision()
                    || !calendar.equals(analysis.getCalendarFingerprint())) {
                analysis.setCalendarFingerprint(calendar);
                analysis.setInputRevision(game.getTierInputRevision());
                invalidation.queueFrom(analysis, analysis.getStartDate(), "Tier inputs changed");
            }
            if (range.end().isAfter(analysis.getEndDate())) {
                analysis.setEndDate(range.end());
                invalidation.queueFrom(analysis, range.end(), "Extending the requested analysis range");
            }
        }
        return key;
    }

    private void validateSize(Integer min, Integer max) {
        if (min == null || max == null || max < min || (long) max - min + 1 > 2000)
            throw new BadRequestException("Tier analysis supports pool sizes from 1 to 2000");
    }

    private void reset(TierAnalysis a, long inputRevision) {
        snapshots.deleteForAnalysis(a.getId()); statistics.deleteForAnalysis(a.getId());
        a.setInputRevision(inputRevision); a.setGeneration(a.getGeneration() + 1);
        a.setProcessedDraws(0); a.setProcessedThrough(null);
        a.setStateJson(mapper.writeValueAsString(TierReplayState.initial(a)));
        a.setStatus(TierAnalysis.Status.QUEUED); a.setMessage("Tier analysis queued");
        a.setLeaseToken(null); a.setLeaseUntil(null); a.setNextAttemptAt(Instant.now()); a.setDirtyFrom(null);
    }

    @Transactional
    public void reconcile(Long gameId) {
        var game = games.findLockedById(gameId).orElse(null);
        if (game == null || game.getLifecycle() != GameLifecycle.ACTIVE || game.getRules() == null) return;
        var configured = settings.findById(gameId).orElse(null);
        if (configured != null) invalidation.settingsChanged(game, configured);
        invalidation.calendarChanged(game, coverage.fingerprint(game));
        long revision = configured == null ? 0 : configured.getRevision();
        for (var a : analyses.findByGameModeIdAndFormatVersionOrderById(gameId, game.getFormatVersion())) {
            if (a.getSettingsRevision() != revision || a.getStatus() == TierAnalysis.Status.STALE) continue;
            if (a.getInputRevision() != game.getTierInputRevision()) {
                a.setInputRevision(game.getTierInputRevision());
                invalidation.queueFrom(a, a.getStartDate(), "Recovering accepted draw changes");
            }
            LocalDate latest = draws.latestTierDrawDate(gameId, game.getFormatVersion(), a.getDrawSlot(), coverage.latestCompleted(game));
            if (latest != null && latest.isAfter(a.getEndDate())) {
                a.setEndDate(latest);
                invalidation.queueFrom(a, latest, "Recovering newer stored draws");
            }
        }
    }

    @Transactional
    public Long claim(String id, String token) {
        var gameId = analyses.findGameId(id).orElse(null);
        if (gameId == null || games.findLockedById(gameId).isEmpty()) return null;
        var a = analyses.findLockedById(id).orElse(null);
        Instant now = Instant.now();
        if (a == null || !List.of(TierAnalysis.Status.QUEUED, TierAnalysis.Status.BUILDING,
                TierAnalysis.Status.WAITING_HISTORY, TierAnalysis.Status.FAILED).contains(a.getStatus())
                || a.getNextAttemptAt() != null && a.getNextAttemptAt().isAfter(now)
                || a.getLeaseUntil() != null && a.getLeaseUntil().isAfter(now)) return null;
        a.setLeaseToken(token); a.setLeaseUntil(now.plusSeconds(60));
        return a.getGeneration();
    }

    @Transactional
    public boolean step(String id, String token, long generation) {
        var gameId = analyses.findGameId(id).orElse(null);
        if (gameId == null) return false;
        var game = games.findLockedById(gameId).orElse(null);
        if (game == null) return false;
        var a = analyses.findLockedById(id).orElse(null);
        if (a == null || !token.equals(a.getLeaseToken()) || a.getGeneration() != generation) return false;
        var configured = settings.findById(gameId).orElse(null);
        if (game.getLifecycle() != GameLifecycle.ACTIVE || game.getFormatVersion() != a.getFormatVersion()
                || (configured == null ? 0 : configured.getRevision()) != a.getSettingsRevision()) {
            a.setStatus(TierAnalysis.Status.STALE); release(a, 0);
            a.setMessage("Rules or tier assignment settings changed"); return false;
        }
        String calendar = coverage.fingerprint(game);
        if (a.getInputRevision() != game.getTierInputRevision() || !calendar.equals(a.getCalendarFingerprint())) {
            a.setCalendarFingerprint(calendar); a.setInputRevision(game.getTierInputRevision());
            invalidation.queueFrom(a, a.getStartDate(), "Recovering changed tier inputs"); return false;
        }
        rewind(a);
        if (schedules.slots(game).stream().filter(s -> s.slotKey().equals(a.getDrawSlot()))
                .allMatch(s -> s.drawDays().isEmpty())) {
            a.setStatus(TierAnalysis.Status.WAITING_HISTORY);
            a.setMessage("Configure draw days before calculating history coverage");
            release(a, 15); return false;
        }
        if (a.getProcessedDraws() == 0 || a.getStatus() == TierAnalysis.Status.WAITING_HISTORY
                || a.getStatus() == TierAnalysis.Status.QUEUED) {
            var found = coverage.coverage(game, a.getStartDate(), a.getEndDate(), a.getDrawSlot());
            if (!found.ready()) {
                a.setStatus(TierAnalysis.Status.WAITING_HISTORY);
                a.setMessage("Waiting for " + found.missing().size() + " missing draws");
                release(a, 15); return false;
            }
        }
        a.setStatus(TierAnalysis.Status.BUILDING); a.setMessage("Calculating pre-draw tiers");
        var state = mapper.readValue(a.getStateJson(), TierReplayState.class);
        var ids = draws.findTierPageIds(gameId, a.getFormatVersion(), a.getDrawSlot(),
                a.getStartDate(), a.getEndDate(), a.getProcessedThrough(), PageRequest.of(0, BATCH_SIZE));
        if (ids.isEmpty()) {
            a.setProcessedThrough(a.getEndDate()); a.setStatus(TierAnalysis.Status.READY);
            a.setMessage("Tier analysis complete"); release(a, 0); return false;
        }
        var page = draws.findTierPageWithPicks(ids);
        try {
            for (var draw : page) state.classify(draw, a);
        } catch (IllegalArgumentException error) {
            a.setStatus(TierAnalysis.Status.INCOMPLETE);
            a.setMessage(error.getMessage()); release(a, 0); return false;
        }
        Map<String, Long> catalog = new HashMap<>();
        for (int count : new int[]{a.getWhitePickCount(), a.getRedPickCount()}) {
            if (count > 0) for (var c : combinations.findByPickCountOrderByHotCountDescMidCountDesc(count))
                catalog.put(combinationKey(count, c.getHotCount(), c.getMidCount(), c.getColdCount()), c.getId());
        }
        Map<String, TierCombinationStats> totals = new HashMap<>();
        for (var s : statistics.findByAnalysisId(id)) totals.put(s.getPoolType() + ":" + s.getCombinationId(), s);
        var cutoffs = new TierCutoffs(a.getHotPercent(), a.getMidPercent());
        for (var draw : page) {
            List<WinningTierResponse> winners = state.classify(draw, a);
            var snapshot = new DrawTierSnapshot();
            snapshot.setAnalysisId(id); snapshot.setDrawResultId(draw.getId()); snapshot.setDrawDate(draw.getDrawDate());
            snapshot.setDrawOrdinal(a.getProcessedDraws() + 1);
            for (var pool : PoolType.values()) {
                int count = pool == PoolType.WHITE ? a.getWhitePickCount() : a.getRedPickCount();
                if (count == 0) continue;
                int hot = (int) winners.stream().filter(w -> w.poolType() == pool && w.tier() == Tier.HOT).count();
                int mid = (int) winners.stream().filter(w -> w.poolType() == pool && w.tier() == Tier.MID).count();
                Long combinationId = catalog.get(combinationKey(count, hot, mid, count - hot - mid));
                if (combinationId == null) throw new IllegalStateException("Missing shared tier combination definition");
                if (pool == PoolType.WHITE) snapshot.setMainCombinationId(combinationId);
                else snapshot.setBonusCombinationId(combinationId);
                var total = totals.computeIfAbsent(pool + ":" + combinationId, ignored -> {
                    var created = new TierCombinationStats();
                    created.setAnalysisId(id); created.setPoolType(pool); created.setCombinationId(combinationId);
                    return created;
                });
                total.setOccurrences(total.getOccurrences() + 1);
            }
            snapshot.setWinningTiersJson(mapper.writeValueAsString(winners));
            state.advance(winners, draw.getDrawDate(), cutoffs);
            if (snapshot.getDrawOrdinal() % BATCH_SIZE == 0)
                snapshot.setCheckpointJson(mapper.writeValueAsString(state));
            entityManager.persist(snapshot);
            a.setProcessedDraws(snapshot.getDrawOrdinal()); a.setProcessedThrough(draw.getDrawDate());
        }
        for (var total : totals.values()) if (total.getId() == null) entityManager.persist(total);
        a.setStateJson(mapper.writeValueAsString(state));
        a.setLeaseUntil(Instant.now().plusSeconds(60));
        return true;
    }

    private void rewind(TierAnalysis a) {
        LocalDate dirty = a.getDirtyFrom();
        if (dirty == null) return;
        if (a.getProcessedThrough() == null || dirty.isAfter(a.getProcessedThrough())) {
            a.setDirtyFrom(null); return;
        }
        var checkpoint = snapshots.findTopByAnalysisIdAndDrawDateLessThanAndCheckpointJsonIsNotNullOrderByDrawDateDesc(a.getId(), dirty);
        var state = checkpoint.map(s -> mapper.readValue(s.getCheckpointJson(), TierReplayState.class))
                .orElseGet(() -> TierReplayState.initial(a));
        LocalDate prefixStart = checkpoint.map(s -> s.getDrawDate().plusDays(1)).orElse(a.getStartDate());
        if (prefixStart.isBefore(dirty)) {
            var prefix = snapshots.findByAnalysisIdAndDrawDateBetweenOrderByDrawDateAsc(
                    a.getId(), prefixStart, dirty.minusDays(1), PageRequest.of(0, BATCH_SIZE));
            for (var snapshot : prefix)
                state.advance(winners(snapshot.getWinningTiersJson()), snapshot.getDrawDate(),
                        new TierCutoffs(a.getHotPercent(), a.getMidPercent()));
        }
        Map<String, Long> removed = new HashMap<>();
        for (var frequency : snapshots.mainFrequenciesFrom(a.getId(), dirty))
            removed.put(PoolType.WHITE + ":" + frequency.getCombinationId(), frequency.getOccurrences());
        for (var frequency : snapshots.bonusFrequenciesFrom(a.getId(), dirty))
            removed.put(PoolType.RED + ":" + frequency.getCombinationId(), frequency.getOccurrences());
        for (var total : statistics.findByAnalysisId(a.getId())) {
            long remaining = total.getOccurrences() - removed.getOrDefault(total.getPoolType() + ":" + total.getCombinationId(), 0L);
            if (remaining < 0) throw new IllegalStateException("Tier combination aggregate is inconsistent with saved snapshots");
            total.setOccurrences(remaining);
        }
        var last = snapshots.findTopByAnalysisIdAndDrawDateLessThanOrderByDrawDateDesc(a.getId(), dirty);
        a.setProcessedThrough(last.map(DrawTierSnapshot::getDrawDate).orElse(null));
        a.setProcessedDraws(last.map(DrawTierSnapshot::getDrawOrdinal).orElse(0L));
        a.setStateJson(mapper.writeValueAsString(state));
        snapshots.deleteSuffix(a.getId(), dirty);
        a.setDirtyFrom(null);
    }

    @Transactional
    public void failed(String id, String token, long generation, String reason) {
        withLease(id, token, generation, a -> {
            a.setStatus(TierAnalysis.Status.FAILED);
            a.setMessage(reason == null ? "Tier analysis failed" : reason.substring(0, Math.min(1900, reason.length())));
            release(a, 30);
        });
    }

    @Transactional
    public void releaseWork(String id, String token, long generation) {
        withLease(id, token, generation, a -> release(a, 0));
    }

    private void withLease(String id, String token, long generation, java.util.function.Consumer<TierAnalysis> action) {
        var gameId = analyses.findGameId(id).orElse(null);
        if (gameId == null || games.findLockedById(gameId).isEmpty()) return;
        analyses.findLockedById(id).filter(a -> token.equals(a.getLeaseToken()) && a.getGeneration() == generation).ifPresent(action);
    }

    private void release(TierAnalysis a, int delay) {
        a.setLeaseToken(null); a.setLeaseUntil(null); a.setNextAttemptAt(Instant.now().plusSeconds(delay));
    }

    public List<WinningTierResponse> winners(String json) {
        return mapper.readValue(json, new TypeReference<List<WinningTierResponse>>() {});
    }

    public static String combinationKey(int count, int hot, int mid, int cold) {
        return count + ":" + hot + ":" + mid + ":" + cold;
    }

}
