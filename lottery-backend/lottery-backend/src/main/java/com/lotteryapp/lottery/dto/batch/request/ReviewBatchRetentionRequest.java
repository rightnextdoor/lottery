package com.lotteryapp.lottery.dto.batch.request;

import jakarta.validation.constraints.*;
import java.time.Instant;

public record ReviewBatchRetentionRequest(@NotBlank @Size(max = 36) String reviewId,
        @NotBlank @Size(max = 100) String timeZoneId, @Min(1) @Max(100) Integer size,
        Instant afterCreatedAt, @Positive Long afterBatchId) {
    public int resolvedSize() { return size == null ? 25 : size; }
}
