package com.lotteryapp.lottery.dto.tier.request;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

public record ReplaceTierSettingsRequest(
        @NotNull @Positive Long gameModeId, Integer hotPercent, Integer midPercent) {}
