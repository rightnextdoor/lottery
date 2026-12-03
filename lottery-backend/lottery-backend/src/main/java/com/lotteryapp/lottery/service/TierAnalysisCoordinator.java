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
        String key = key(game.getId() + "|" + game.getFormatVersion() + "|" + range.slot() + "|"
                + range.start() + "|" + revision + "|" + CALCULATION_VERSION);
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
                reset(analysis, game.getTierInputRevision());
            }
            if (range.end().isAfter(analysis.getEndDate())) {
                analysis.setEndDate(range.end());
                analysis.setGeneration(analysis.getGeneration() + 1);
                analysis.setStatus(TierAnalysis.Status.QUEUED);
                analysis.setLeaseToken(null); analysis.setLeaseUntil(null); analysis.setNextAttemptAt(Instant.now());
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
    public boolean step(String id, String token) {
        var gameId = analyses.findGameId(id).orElse(null);
        if (gameId == null) return false;
        var game = games.findLockedById(gameId).orElse(null);
        if (game == null) return false;
        var a = analyses.findLockedById(id).orElse(null);
        if (a == null) return false;
        var configured = settings.findById(gameId).orElse(null);
        if (game.getLifecycle() != GameLifecycle.ACTIVE || game.getFormatVersion() != a.getFormatVersion()
                || (configured == null ? 0 : configured.getRevision()) != a.getSettingsRevision()) {
            a.setStatus(TierAnalysis.Status.STALE); a.setLeaseToken(null); a.setLeaseUntil(null);
            a.setMessage("Rules or tier assignment settings changed"); return false;
        }
        if (a.getStatus() == TierAnalysis.Status.READY || a.getStatus() == TierAnalysis.Status.INCOMPLETE) return false;
        if (a.getLeaseToken() != null && !a.getLeaseToken().equals(token)
                && a.getLeaseUntil() != null && a.getLeaseUntil().isAfter(Instant.now())) return false;
        String calendar = coverage.fingerprint(game);
        if (a.getInputRevision() != game.getTierInputRevision() || !calendar.equals(a.getCalendarFingerprint())) {
            a.setCalendarFingerprint(calendar);
            reset(a, game.getTierInputRevision());
        }
        a.setLeaseToken(token); a.setLeaseUntil(Instant.now().plusSeconds(60));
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

    @Transactional
    public void failed(String id, String token, String reason) {
        var gameId = analyses.findGameId(id).orElse(null);
        if (gameId == null || games.findLockedById(gameId).isEmpty()) return;
        analyses.findLockedById(id).filter(a -> token.equals(a.getLeaseToken()) || a.getLeaseToken() == null).ifPresent(a -> {
            a.setStatus(TierAnalysis.Status.FAILED);
            a.setMessage(reason == null ? "Tier analysis failed" : reason.substring(0, Math.min(1900, reason.length())));
            release(a, 30);
        });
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

    private static String key(String input) {
        try { return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                .digest(input.getBytes(java.nio.charset.StandardCharsets.UTF_8))); }
        catch (java.security.NoSuchAlgorithmException error) { throw new IllegalStateException(error); }
    }
}
