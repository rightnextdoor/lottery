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
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.time.LocalDate;
import java.util.*;

@Service @RequiredArgsConstructor
public class TicketGeneratorService {
    private final RuleChangeService ruleChanges;
    private final DrawResultRepository draws;
    private final TierAnalysisRepository analyses;
    private final TierAssignmentSettingsRepository settings;
    private final HistoryCoverageService coverage;
    private final DrawScheduleService schedules;
    private final TierAnalysisService tiers;
    private final TicketSelectionService selections;
    private final GenerationChoicesService choices;
    private final RulesReadinessService rulesReadiness;
    private final PlatformTransactionManager transactions;
    private final TicketGeneratorEngine engine = new TicketGeneratorEngine();

    private record Setup(long format, String slot, LocalDate start, LocalDate end, boolean analyzed) {}

    public GeneratedBatchResponse generate(GenerateBatchRequest request) {
        if (request == null || request.gameModeId() == null || request.gameModeId() <= 0)
            throw new BadRequestException("A positive gameModeId is required");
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
        }
        var readyState = state;
        return transaction(() -> generateLocked(request, setup, readyState));
    }

    private Setup preflight(GenerateBatchRequest request) {
        var game = ruleChanges.activateDueForGame(request.gameModeId());
        choices.normalize(game, request);
        String slot = schedules.resolveSlot(game, request.drawSlot());
        boolean analyzed = request.ticketSpecs().stream().anyMatch(spec -> spec.mainCombinationId() != null || spec.bonusCombinationId() != null);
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
        return new Setup(game.getFormatVersion(), slot, start, end, analyzed);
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
        var white = state == null ? List.<NumberBall>of() : state.white();
        var red = state == null ? List.<NumberBall>of() : state.red();
        List<String> warnings = new ArrayList<>();
        Set<Integer> excludedWhite = new HashSet<>(), excludedRed = new HashSet<>();
        if (request.resolvedExclude()) {
            LocalDate latest = draws.latestTierDrawDate(game.getId(), game.getFormatVersion(), setup.slot(), setup.end());
            if (latest != null && (setup.start() == null || !latest.isBefore(setup.start()))) {
                var draw = draws.findByGameModeIdAndDrawDateAndDrawSlot(game.getId(), latest, setup.slot()).orElseThrow();
                for (var pick : draw.getPicks())
                    (pick.getPoolType() == PoolType.WHITE ? excludedWhite : excludedRed).add(pick.getNumberValue());
            } else warnings.add("Latest draw numbers are not available for the selected range and slot; exclusions could not be applied.");
        }
        var context = new GeneratorContext(rules, white, red, request.resolvedFavor(), request.resolvedExclude(), excludedWhite, excludedRed);
        List<GeneratorSpec> specs = new ArrayList<>();
        for (var requested : request.ticketSpecs()) {
            var selected = selections.resolve(game, requested.mainCombinationId(), requested.bonusCombinationId());
            specs.add(new GeneratorSpec(requested.resolvedTicketCount(), selected.main(), selected.bonus(),
                    TicketGenerationRules.allocations(rules, requested.resolvedTicketCount(), requested.playTypeCounts())));
        }
        var result = engine.generate(context, specs);
        var readiness = rulesReadiness.inspect(game.getRules());
        readiness.warnings().forEach(result::warn);
        warnings.forEach(result::warn);
        long choicesRevision = choices.save(game, request);
        var specResults = result.getSpecResults().stream().map(spec -> new GeneratedSpecResultResponse(
                spec.getSpecNumber(), spec.getTicketCount(),
                spec.isExcludeLastDrawNumbers(), spec.getTickets().stream().map(t -> new GeneratedTicketResponse(
                        t.ticketNumber(), new GeneratedPicksResponse(t.picks().white(), t.picks().red()), t.playType())).toList(),
                spec.getWarnings(), spec.getMainCombinationId(), spec.getBonusCombinationId(), spec.isFavorFrequentlyDrawnNumbers())).toList();
        var status = state == null ? null : state.analysis();
        return new GeneratedBatchResponse(specResults, result.getWarnings(),
                new GenerationContextResponse(game.getId(), game.getFormatVersion(), setup.slot(),
                        setup.start(), setup.end(), status == null ? null : status.analysisId(),
                        status == null ? null : status.settingsRevision(), status == null ? null : status.inputRevision(), request.resolvedFavor(), request.resolvedExclude(), choicesRevision, readiness));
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
