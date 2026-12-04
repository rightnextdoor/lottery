package com.lotteryapp.lottery.dto.batch.response;

import lombok.Builder;
import java.time.Instant;
import java.util.List;

@Builder
public record BatchListItemResponse(BatchSummaryResponse batch, Instant createdAt, Instant lastActivityAt,
        String status, boolean keepForever, Instant expiresAt, String invalidReason, String assignmentError,
        List<CheckFailureResponse> checkFailures, boolean canRetry) {}
