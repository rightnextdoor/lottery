package com.lotteryapp.lottery.dto.batch.request;

import jakarta.validation.constraints.*;
import java.time.Instant;

public record ReviewBatchRetentionRequest(@Min(1) @Max(100) Integer size,
        Instant afterCreatedAt, @Positive Long afterBatchId) {
    public int resolvedSize() { return size == null ? 20 : size; }
}
