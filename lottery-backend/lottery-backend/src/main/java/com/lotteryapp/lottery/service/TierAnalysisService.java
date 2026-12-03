package com.lotteryapp.lottery.service;

import com.lotteryapp.common.exception.*;
import com.lotteryapp.lottery.domain.numbers.*;
import com.lotteryapp.lottery.domain.numbers.tier.*;
import com.lotteryapp.lottery.dto.numberball.response.NumberBallResponse;
import com.lotteryapp.lottery.dto.tier.request.*;
import com.lotteryapp.lottery.dto.tier.response.*;
import com.lotteryapp.lottery.repository.*;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import java.math.*;
import java.time.LocalDate;
import java.util.*;
import java.util.function.Function;

@Service @RequiredArgsConstructor
public class TierAnalysisService {
    private final TierConfigurationService configuration;
    private final TierAnalysisCoordinator coordinator;
    private final HistoryImportService imports;
    private final TierAnalysisRepository analyses;
    private final TierAssignmentSettingsRepository settings;
    private final DrawTierSnapshotRepository snapshots;
    private final GameModeRepository games;
    private final DrawScheduleService schedules;
    private final HistoryCoverageService coverage;
    private final PlatformTransactionManager transactionManager;
    private final JsonMapper mapper = JsonMapper.builder().build();

    private record Selection(String id, TierAnalysisCoordinator.Range range, Map<String, Object> history,
                             TierCombinationsResponse definitions) {}
    private record View(TierAnalysis analysis, TierAnalysisStatusResponse status) {}

    public record GenerationState(TierAnalysisStatusResponse analysis, List<NumberBall> white, List<NumberBall> red) {}

    public GenerationState generationState(TierAnalysisRequest request) {
        var selected = select(request);
        return read(selected, view -> {
            if (!view.status().ready()) return new GenerationState(view.status(), List.of(), List.of());
            var state = restore(view.analysis(), selected.range().end());
            return new GenerationState(view.status(), generationPool(state, PoolType.WHITE), generationPool(state, PoolType.RED));
        });
    }

    private List<NumberBall> generationPool(TierReplayState state, PoolType pool) {
        return state.getNumbers().stream().filter(n -> n.getPoolType() == pool).map(n -> NumberBall.builder()
                .poolType(pool).numberValue(n.getNumberValue()).tierCount(n.getTierCount()).totalCount(n.getTotalCount())
                .lastDrawnDate(n.getLastDrawnDate()).tier(n.getTier()).statusChange(n.getStatusChange()).build()).toList();
    }

    private Selection select(TierAnalysisRequest request) {
        if (request.getGameModeId() == null || request.getGameModeId() <= 0)
            throw new BadRequestException("A positive gameModeId is required");
        var definitions = configuration.combinations(request.getGameModeId());
        var range = coordinator.resolve(request);
        var history = imports.readiness(range.gameModeId(), range.start(), range.end(), range.slot(), 0);
        return new Selection(coordinator.prepare(range), range, history, definitions);
    }

    public TierAnalysisStatusResponse status(TierAnalysisRequest request) {
        var selected = select(request);
        return read(selected, view -> view.status());
    }

    public TierAnalysisMatrixResponse matrix(TierAnalysisRequest request) {
        var selected = select(request);
        return read(selected, view -> {
            if (!view.status().ready()) return new TierAnalysisMatrixResponse(view.status(), null, null);
            var state = restore(view.analysis(), selected.range().end());
            return new TierAnalysisMatrixResponse(view.status(), pool(state, PoolType.WHITE),
                    view.analysis().getRedPickCount() == 0 ? null : pool(state, PoolType.RED));
        });
    }

    public TierAnalysisListResponse list(GetTierListRequest request) {
        if (request.getPoolType() == null || request.getTier() == null)
            throw new BadRequestException("poolType and tier are required");
        var selected = select(request);
        return read(selected, view -> {
            if (!view.status().ready()) return new TierAnalysisListResponse(view.status(), null);
            var state = restore(view.analysis(), selected.range().end());
            return new TierAnalysisListResponse(view.status(), sorted(state).stream()
                    .filter(n -> n.getPoolType() == request.getPoolType() && n.getTier() == request.getTier()).toList());
        });
    }

    public TierHistoryResponse history(TierAnalysisRequest request) {
        if (request.getPageNumber() < 0 || request.getPageSize() < 1 || request.getPageSize() > 100)
            throw new BadRequestException("pageNumber must be >= 0 and pageSize must be 1..100");
        var selected = select(request);
        return read(selected, view -> {
            if (!view.status().ready()) return new TierHistoryResponse(view.status(), List.of(),
                    request.getPageNumber(), request.getPageSize(), 0, 0);
            var page = snapshots.findByAnalysisIdAndDrawDateLessThanEqual(selected.id(), selected.range().end(),
                    PageRequest.of(request.getPageNumber(), request.getPageSize(), Sort.by("drawDate").ascending()));
            return new TierHistoryResponse(view.status(), page.getContent().stream().map(s ->
                    new DrawTierSnapshotResponse(s.getDrawResultId(), s.getDrawDate(), view.analysis().getDrawSlot(),
                            s.getDrawOrdinal(), s.getMainCombinationId(), s.getBonusCombinationId(),
                            coordinator.winners(s.getWinningTiersJson()))).toList(),
                    page.getNumber(), page.getSize(), page.getTotalElements(), page.getTotalPages());
        });
    }

    public TierCombinationStatisticsResponse combinations(TierAnalysisRequest request) {
        var selected = select(request);
        return read(selected, view -> {
            boolean ready = view.status().ready();
            var main = ready ? frequencies(snapshots.mainFrequencies(selected.id(), selected.range().end())) : Map.<Long, Long>of();
            var bonus = ready ? frequencies(snapshots.bonusFrequencies(selected.id(), selected.range().end())) : Map.<Long, Long>of();
            long total = view.status().rangeDraws();
            return new TierCombinationStatisticsResponse(request.getGameModeId(), view.status(),
                    statistics(selected.definitions().main(), main, total, ready),
                    statistics(selected.definitions().bonus(), bonus, total, ready));
        });
    }

    private List<TierCombinationStatisticResponse> statistics(List<TierCombinationResponse> definitions,
                                                               Map<Long, Long> frequencies, long total, boolean ready) {
        return definitions.stream().map(c -> {
            long occurrences = frequencies.getOrDefault(c.id(), 0L);
            BigDecimal percentage = !ready || total < 3 ? null : BigDecimal.valueOf(occurrences)
                    .multiply(BigDecimal.valueOf(100)).divide(BigDecimal.valueOf(total), 2, RoundingMode.HALF_UP);
            return new TierCombinationStatisticResponse(c.id(), c.pickCount(), c.hotCount(), c.midCount(), c.coldCount(),
                    ready ? occurrences : null, ready ? total : null, percentage);
        }).toList();
    }

    private Map<Long, Long> frequencies(List<DrawTierSnapshotRepository.Frequency> rows) {
        Map<Long, Long> result = new HashMap<>();
        for (var row : rows) result.put(row.getCombinationId(), row.getOccurrences());
        return result;
    }

    private <T> T read(Selection selected, Function<View, T> reader) {
        return new TransactionTemplate(transactionManager).execute(tx -> {
            var game = games.findLockedById(selected.range().gameModeId())
                    .orElseThrow(() -> new NotFoundException("GameMode not found"));
            var a = analyses.findById(selected.id()).orElseThrow(() -> new BadRequestException("Rules changed; request the analysis again"));
            var configured = settings.findById(game.getId()).orElse(null);
            boolean current = a.getFormatVersion() == game.getFormatVersion()
                    && a.getInputRevision() == game.getTierInputRevision()
                    && a.getSettingsRevision() == (configured == null ? 0 : configured.getRevision())
                    && coverage.fingerprint(game).equals(a.getCalendarFingerprint());
            boolean covered = Boolean.TRUE.equals(selected.history().getOrDefault("drawsReady", selected.history().get("ready")));
            covered = covered && schedules.slots(game).stream()
                    .anyMatch(s -> s.slotKey().equals(a.getDrawSlot()) && !s.drawDays().isEmpty());
            boolean ready = current && covered && a.getProcessedThrough() != null
                    && !a.getProcessedThrough().isBefore(selected.range().end())
                    && (a.getDirtyFrom() == null || a.getDirtyFrom().isAfter(selected.range().end()))
                    && a.getStatus() != TierAnalysis.Status.INCOMPLETE && a.getStatus() != TierAnalysis.Status.FAILED;
            long total = snapshots.countByAnalysisIdAndDrawDateLessThanEqual(a.getId(), selected.range().end());
            var status = !current ? TierAnalysis.Status.STALE : !covered ? TierAnalysis.Status.WAITING_HISTORY
                    : ready ? TierAnalysis.Status.READY : a.getStatus();
            String message = !current ? "Stored draws or tier settings changed; request the analysis again"
                    : !covered ? "Waiting for draw history" : ready ? "Tier analysis ready" : a.getMessage();
            var response = new TierAnalysisStatusResponse(a.getId(), a.getGameModeId(), a.getFormatVersion(),
                    a.getSettingsRevision(), a.getCalculationVersion(), a.getDrawSlot(), a.getStartDate(), selected.range().end(),
                    a.getEndDate(), a.getProcessedThrough(), a.getProcessedDraws(), total, status, ready,
                    a.getHotPercent(), a.getMidPercent(), 100 - a.getHotPercent() - a.getMidPercent(),
                    message, selected.history(), a.getGeneration(), a.getDirtyFrom(), a.getInputRevision());
            return reader.apply(new View(a, response));
        });
    }

    private TierReplayState restore(TierAnalysis a, LocalDate end) {
        if (a.getProcessedThrough() != null && a.getProcessedThrough().equals(end))
            return mapper.readValue(a.getStateJson(), TierReplayState.class);
        var checkpoint = snapshots.findTopByAnalysisIdAndDrawDateLessThanEqualAndCheckpointJsonIsNotNullOrderByDrawDateDesc(a.getId(), end);
        var state = checkpoint.map(s -> mapper.readValue(s.getCheckpointJson(), TierReplayState.class))
                .orElseGet(() -> TierReplayState.initial(a));
        LocalDate start = checkpoint.map(s -> s.getDrawDate().plusDays(1)).orElse(a.getStartDate());
        if (!start.isAfter(end)) {
            var suffix = snapshots.findByAnalysisIdAndDrawDateBetweenOrderByDrawDateAsc(
                    a.getId(), start, end, PageRequest.of(0, TierAnalysisCoordinator.BATCH_SIZE));
            for (var snapshot : suffix) state.advance(coordinator.winners(snapshot.getWinningTiersJson()),
                    snapshot.getDrawDate(), new TierCutoffs(a.getHotPercent(), a.getMidPercent()));
        }
        return state;
    }

    private TierPoolResponse pool(TierReplayState state, PoolType pool) {
        var numbers = sorted(state).stream().filter(n -> n.getPoolType() == pool).toList();
        return new TierPoolResponse(numbers.stream().filter(n -> n.getTier() == Tier.HOT).toList(),
                numbers.stream().filter(n -> n.getTier() == Tier.MID).toList(),
                numbers.stream().filter(n -> n.getTier() == Tier.COLD).toList());
    }

    private List<NumberBallResponse> sorted(TierReplayState state) {
        return state.getNumbers().stream().sorted(Comparator.comparing(NumberBallResponse::getTierCount).reversed()
                .thenComparing(NumberBallResponse::getLastDrawnDate, Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(NumberBallResponse::getNumberValue)).toList();
    }
}
