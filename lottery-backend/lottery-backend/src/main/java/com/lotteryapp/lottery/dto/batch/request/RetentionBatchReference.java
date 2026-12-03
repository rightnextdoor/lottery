package com.lotteryapp.lottery.dto.batch.request;

import jakarta.validation.constraints.*;
import java.time.Instant;

public record RetentionBatchReference(@NotNull @Positive Long batchId,
        @NotNull @Min(0) Long retentionRevision, @NotNull Instant expiresAt) {}
