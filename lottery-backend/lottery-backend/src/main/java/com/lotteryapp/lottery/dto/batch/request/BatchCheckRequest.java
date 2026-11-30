package com.lotteryapp.lottery.dto.batch.request;

import jakarta.validation.constraints.NotNull;

import java.time.LocalDate;

public record BatchCheckRequest(
        @NotNull Long batchId,
        LocalDate drawDate,
        String drawSlot
) {
    public BatchCheckRequest(Long batchId, LocalDate drawDate) {
        this(batchId, drawDate, null);
    }
}
