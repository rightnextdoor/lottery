package com.lotteryapp.lottery.dto.batch.response;

import lombok.Builder;
import java.time.Instant;
import java.util.List;

@Builder
public record BatchDetailResponse(BatchSummaryResponse batch, Instant createdAt, String status,
        boolean keepForever, Instant expiresAt, List<BatchTicketNumbersResponse> tickets,
        String invalidReason, String assignmentError, List<CheckFailureResponse> checkFailures) {}
