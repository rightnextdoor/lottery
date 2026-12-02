package com.lotteryapp.lottery.dto.gamemode.request;

import jakarta.validation.constraints.NotNull;

public record GetGameFieldConflictsRequest(@NotNull Long gameModeId, Boolean pendingOnly) {}
