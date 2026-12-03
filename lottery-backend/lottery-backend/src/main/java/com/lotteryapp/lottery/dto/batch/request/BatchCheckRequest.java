package com.lotteryapp.lottery.dto.batch.request;

import jakarta.validation.constraints.*;
import java.time.LocalDate;

public record BatchCheckRequest(@NotNull @Positive Long batchId, LocalDate drawDate, String drawSlot, Boolean retry) {}
