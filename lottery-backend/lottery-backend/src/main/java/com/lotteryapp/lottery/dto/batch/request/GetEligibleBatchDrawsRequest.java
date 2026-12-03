package com.lotteryapp.lottery.dto.batch.request;

import jakarta.validation.constraints.*;

public record GetEligibleBatchDrawsRequest(@NotNull @Positive Long batchId, @Min(0) Integer page,
        @Min(1) @Max(100) Integer size) {}
