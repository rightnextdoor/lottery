package com.lotteryapp.lottery.dto.batch.request;

import jakarta.validation.constraints.*;
import java.time.LocalDate;

public record AssignBatchDrawRequest(@NotNull @Positive Long batchId, @NotNull LocalDate drawDate, String drawSlot) {}
