package com.lotteryapp.lottery.ingestion;

import com.lotteryapp.common.exception.*;
import com.lotteryapp.lottery.domain.gamemode.*;
import com.lotteryapp.lottery.domain.source.SourceCapability;
import com.lotteryapp.lottery.ingestion.adapter.ExtractionRequest;
import com.lotteryapp.lottery.repository.GameModeRepository;
import com.lotteryapp.lottery.service.DrawScheduleService;
import com.lotteryapp.lottery.service.RuleChangeService;
import java.time.LocalDate;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class ExtractionContextFactory {
    private final GameModeRepository games;
    private final DrawScheduleService schedules;
    private final com.lotteryapp.lottery.service.HistoryCoverageService coverage;

    @Transactional(readOnly = true)
    public ExtractionRequest request(Long id, String state, SourceCapability capability, LocalDate start, LocalDate end) {
        if (id == null) return new ExtractionRequest(null, "GAME_LIST", null, state, capability, start, end, null, List.of(), "MULTI".equals(state), null, null, true);
        GameMode mode = games.findById(id).orElseThrow(() -> new NotFoundException("GameMode not found"));
        RulesDefinition rules = mode.getRules() == null ? null : RulesDefinition.from(mode.getRules());
        LocalDate today = LocalDate.now(RuleChangeService.zoneFor(mode));
        if (end == null || end.isAfter(today)) end = today;
        if (rules != null && rules.formatStartDate() != null && (start == null || start.isBefore(rules.formatStartDate())))
            start = rules.formatStartDate();
        if (start != null && end.isBefore(start)) throw new BadRequestException("Requested range is outside the active rule format");
        String selected = state;
        if (selected == null || selected.isBlank()) selected = mode.getScope() == GameScope.MULTI_STATE
                ? "MULTI" : mode.getJurisdiction().getCode();
        return new ExtractionRequest(id, mode.getModeKey(), mode.getDisplayName(), selected.toUpperCase(), capability,
                start, end, rules, schedules.slots(mode), mode.getScope() == GameScope.MULTI_STATE, null,
                capability == SourceCapability.DRAW_HISTORY && start != null ? coverage.expected(mode, start, end, null) : null, true);
    }
}
