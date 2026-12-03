package com.lotteryapp.lottery.dto.rules.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.List;

public record UpdateWinningConditionsRequest(@NotNull @Positive Long gameModeId,
        @NotNull List<@NotNull @Valid WinningConditionRequest> winningConditions, String prizeReferenceUrl) {}
