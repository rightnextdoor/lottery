package com.lotteryapp.lottery.service;

import com.lotteryapp.common.exception.BadRequestException;
import com.lotteryapp.lottery.domain.batch.generator.*;
import com.lotteryapp.lottery.domain.gamemode.*;
import com.lotteryapp.lottery.domain.numbers.*;
import com.lotteryapp.lottery.dto.ticketgen.request.*;
import com.lotteryapp.lottery.dto.ticketgen.response.*;
import com.lotteryapp.lottery.dto.tier.request.TierAnalysisRequest;
import com.lotteryapp.lottery.repository.*;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.time.LocalDate;
import java.util.*;

@Service @RequiredArgsConstructor
public class TicketGeneratorService {
    private final RuleChangeService ruleChanges;
    private final NumberBallRepository numbers;
    private final DrawResultRepository draws;
    private final TierAnalysisRepository analyses;
    private final TierAssignmentSettingsRepository settings;
    private final HistoryImportService history;
    private final HistoryCoverageService coverage;
    private final DrawScheduleService schedules;
    private final TierAnalysisService tiers;
    private final TicketSelectionService selections;
    private final PlatformTransactionManager transactions;
    private final TicketGeneratorEngine engine = new TicketGeneratorEngine();

    private record Setup(long format, String slot, LocalDate start, LocalDate end,
                         boolean analyzed, boolean scopedLegacy, boolean legacy, boolean exclude) {}

    public GeneratedBatchResponse generate(GenerateBatchRequest request) {
        validateRequest(request);
        Setup setup = transaction(() -> preflight(request));
        TierAnalysisService.GenerationState state = null;
        if (setup.analyzed()) {
            var selected = new TierAnalysisRequest();
            selected.setGameModeId(request.gameModeId()); selected.setStartDate(setup.start());
            selected.setEndDate(setup.end()); selected.setDrawSlot(setup.slot());
            state = tiers.generationState(selected);
            if (!state.analysis().ready())
                throw new BadRequestException("Requested tier analysis is still processing or waiting for draw history",
                        "TIER_ANALYSIS_NOT_READY", Map.of("analysis", state.analysis()));
        } else if (setup.legacy()) {
            history.requireTierReady(request.gameModeId());
        }
        if (setup.exclude()) history.requireReady(request.gameModeId(), setup.start(), setup.end(), setup.slot(), 1);
        var readyState = state;
        return transaction(() -> generateLocked(request, setup, readyState));
    }

    private void validateRequest(GenerateBatchRequest request) {
        if (request == null || request.gameModeId() == null || request.gameModeId() <= 0)
            throw new BadRequestException("A positive gameModeId is required");
        if (request.ticketSpecs() == null || request.ticketSpecs().isEmpty() || request.ticketSpecs().size() > 100)
            throw new BadRequestException("Provide between 1 and 100 ticket specs");
        long total = 0;
        for (var spec : request.ticketSpecs()) {
            if (spec == null || spec.resolvedTicketCount() < 1 || spec.resolvedTicketCount() > 1000)
                throw new BadRequestException("Each spec must request between 1 and 1000 tickets");
            total += spec.resolvedTicketCount();
        }
        if (total > 1000) throw new BadRequestException("A preview batch may contain at most 1000 tickets");
    }

    private Setup preflight(GenerateBatchRequest request) {
        var game = ruleChanges.activateDueForGame(request.gameModeId());
        game.requireAvailable();
        if (game.getRules() == null) throw new BadRequestException("Active rules are required");
        TicketGenerationRules.validate(game.getRules());
        String slot = schedules.resolveSlot(game, request.drawSlot());
        boolean legacy = false, analyzed = false, exclude = false;
        for (var spec : request.ticketSpecs()) {
            var selection = selections.resolve(game, spec.whiteGroupId(), spec.redGroupId(), spec.mainCombinationId(), spec.bonusCombinationId());
            legacy |= selection.white() != null || selection.red() != null;
            analyzed |= selection.main() != null || selection.bonus() != null;
            exclude |= Boolean.TRUE.equals(spec.excludeLastDrawNumbers());
            TicketGenerationRules.allocations(game.getRules(), spec.resolvedTicketCount(), spec.playTypeCounts());
        }
        boolean scopedLegacy = legacy && (request.startDate() != null || request.endDate() != null || request.drawSlot() != null);
        LocalDate today = LocalDate.now(RuleChangeService.zoneFor(game));
        if (request.startDate() != null && request.startDate().isAfter(today)
                || request.endDate() != null && request.endDate().isAfter(today))
            throw new BadRequestException("Generation dates cannot be in the future");
        LocalDate start = request.startDate() == null ? game.getRules().getFormatStartDate() : request.startDate();
        if (start != null && game.getRules().getFormatStartDate() != null && start.isBefore(game.getRules().getFormatStartDate()))
            start = game.getRules().getFormatStartDate();
        LocalDate end = request.endDate();
        if (end != null && start != null && end.isBefore(start)) throw new BadRequestException("endDate must be on or after the effective start date");
        LocalDate completed = coverage.latestCompleted(game);
        if (end == null) {
            end = draws.latestTierDrawDate(game.getId(), game.getFormatVersion(), slot, completed);
            if (end == null) end = completed;
        } else if (end.isAfter(completed)) end = completed;
        if (start != null && end.isBefore(start)) {
            if (request.endDate() != null) throw new BadRequestException("The requested range contains no completed drawing dates");
            end = start;
        }
        return new Setup(game.getFormatVersion(), slot, start, end, analyzed || scopedLegacy, scopedLegacy, legacy, exclude);
    }

    private GeneratedBatchResponse generateLocked(GenerateBatchRequest request, Setup setup, TierAnalysisService.GenerationState state) {
        var game = ruleChanges.activateDueForGame(request.gameModeId());
        game.requireAvailable();
        if (game.getFormatVersion() != setup.format())
            throw new BadRequestException("Rules changed while preparing the preview; generate again", "GENERATION_CONTEXT_CHANGED", null);
        if (!schedules.resolveSlot(game, setup.slot()).equals(setup.slot()))
            throw new BadRequestException("The selected draw slot changed");
        if (state != null) validateState(game, state);
        var rules = game.getRules();
        TicketGenerationRules.validate(rules);
        var order = Sort.by("numberValue");
        var white = setup.legacy() && !setup.scopedLegacy()
                ? numbers.findByGameModeIdAndPoolType(game.getId(), PoolType.WHITE, order)
                : state == null ? List.<NumberBall>of() : state.white();
        var red = setup.legacy() && !setup.scopedLegacy()
                ? numbers.findByGameModeIdAndPoolType(game.getId(), PoolType.RED, order)
                : state == null ? List.<NumberBall>of() : state.red();
        Set<Integer> excludedWhite = new HashSet<>(), excludedRed = new HashSet<>();
        if (setup.exclude()) {
            LocalDate latest = draws.latestTierDrawDate(game.getId(), game.getFormatVersion(), setup.slot(), setup.end());
            if (latest != null && (setup.start() == null || !latest.isBefore(setup.start()))) {
                var draw = draws.findByGameModeIdAndDrawDateAndDrawSlot(game.getId(), latest, setup.slot()).orElseThrow();
                for (var pick : draw.getPicks())
                    (pick.getPoolType() == PoolType.WHITE ? excludedWhite : excludedRed).add(pick.getNumberValue());
            }
        }
        var context = new GeneratorContext(rules, white, red, GeneratorOptions.defaults(),
                state == null ? null : state.white(), state == null ? null : state.red());
        List<GeneratorSpec> specs = new ArrayList<>();
        for (var requested : request.ticketSpecs()) {
            var selected = selections.resolve(game, requested.whiteGroupId(), requested.redGroupId(),
                    requested.mainCombinationId(), requested.bonusCombinationId());
            boolean exclude = Boolean.TRUE.equals(requested.excludeLastDrawNumbers());
            specs.add(new GeneratorSpec(requested.resolvedTicketCount(), selected.white(), selected.red(), exclude,
                    exclude ? excludedWhite : Set.of(), exclude ? excludedRed : Set.of(),
                    selected.main(), selected.bonus(), TicketGenerationRules.allocations(rules, requested.resolvedTicketCount(), requested.playTypeCounts())));
        }
        var result = engine.generate(context, specs);
        var specResults = result.getSpecResults().stream().map(spec -> new GeneratedSpecResultResponse(
                spec.getSpecNumber(), spec.getTicketCount(), spec.getWhiteGroupId(), spec.getRedGroupId(),
                spec.isExcludeLastDrawNumbers(), spec.getTickets().stream().map(t -> new GeneratedTicketResponse(
                        t.ticketNumber(), new GeneratedPicksResponse(t.picks().white(), t.picks().red()), t.playType())).toList(),
                spec.getWarnings(), spec.getMainCombinationId(), spec.getBonusCombinationId())).toList();
        var status = state == null ? null : state.analysis();
        return new GeneratedBatchResponse(specResults, result.getWarnings(),
                new GenerationContextResponse(game.getId(), game.getFormatVersion(), setup.slot(),
                        setup.start(), setup.end(), status == null ? null : status.analysisId(),
                        status == null ? null : status.settingsRevision(), status == null ? null : status.inputRevision()));
    }

    private void validateState(GameMode game, TierAnalysisService.GenerationState state) {
        var status = state.analysis();
        var configured = settings.findById(game.getId()).orElse(null);
        var analysis = analyses.findById(status.analysisId()).orElse(null);
        if (analysis == null || game.getFormatVersion() != status.formatVersion()
                || game.getTierInputRevision() != status.inputRevision()
                || (configured == null ? 0 : configured.getRevision()) != status.settingsRevision()
                || analysis.getGeneration() != status.generation()
                || analysis.getDirtyFrom() != null && !analysis.getDirtyFrom().isAfter(status.endDate())
                || !coverage.fingerprint(game).equals(analysis.getCalendarFingerprint()))
            throw new BadRequestException("Tier data changed while preparing the preview; generate again",
                    "GENERATION_CONTEXT_CHANGED", null);
    }

    private <T> T transaction(java.util.function.Supplier<T> action) {
        try { return new TransactionTemplate(transactions).execute(tx -> action.get()); }
        catch (IllegalArgumentException error) { throw new BadRequestException(error.getMessage()); }
    }
}
