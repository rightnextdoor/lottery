package com.lotteryapp.lottery.dto.batch.response;

import lombok.Builder;

@Builder
public record RetentionErrorResponse(Long batchId, String batchName, String action, String message, boolean retryable) {}
