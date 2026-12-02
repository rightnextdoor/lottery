package com.lotteryapp.lottery.dto.draw.request;

import jakarta.validation.constraints.NotNull;

public record HistoryImportRequest(@NotNull Long gameModeId) {}

