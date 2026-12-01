package com.lotteryapp.lottery.dto.source.response;

import com.lotteryapp.lottery.domain.source.SourceCapability;
import java.time.Instant;

public record SourceCapabilityHealthResponse(SourceCapability capability, int consecutiveFailures,
        boolean needsAttention, Instant lastAttemptAt, Instant lastSuccessAt, String lastFailureReason) {
}
