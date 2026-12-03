package com.lotteryapp.lottery.dto.rules.request;

import com.lotteryapp.lottery.domain.gamemode.*;
import jakarta.validation.constraints.*;

public record WinningConditionRequest(@NotNull PlayType playType, @NotNull @Min(0) Integer whiteMatches,
        @NotNull @Min(0) Integer redMatches) {
    public WinningCondition toCondition() { return new WinningCondition(playType, whiteMatches, redMatches); }
}
