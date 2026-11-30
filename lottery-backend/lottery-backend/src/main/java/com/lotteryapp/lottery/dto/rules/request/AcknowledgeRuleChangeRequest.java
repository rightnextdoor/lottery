package com.lotteryapp.lottery.dto.rules.request;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

public record AcknowledgeRuleChangeRequest(
        @NotNull @Positive Long gameModeId,
        @NotNull @Positive Long changeId) {
}
