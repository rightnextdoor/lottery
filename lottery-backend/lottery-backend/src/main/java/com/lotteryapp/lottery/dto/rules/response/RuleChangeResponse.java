package com.lotteryapp.lottery.dto.rules.response;

import com.lotteryapp.lottery.domain.gamemode.RuleChange;
import com.lotteryapp.lottery.domain.gamemode.RulesDefinition;
import java.time.*;
import java.util.Map;

public record RuleChangeResponse(
        Long id, Long gameModeId, LocalDate effectiveDate, boolean official,
        RuleChange.Status status, RuleChange.Kind kind, RulesDefinition rules, Map<String, Object> differences,
        Instant appliedAt, boolean notificationAcknowledged
) {}
