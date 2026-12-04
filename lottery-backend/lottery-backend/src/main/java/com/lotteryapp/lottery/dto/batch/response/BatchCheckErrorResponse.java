package com.lotteryapp.lottery.dto.batch.response;

import lombok.Builder;

@Builder
public record BatchCheckErrorResponse(Integer ticketNumber, String errorCode, String message, boolean retryable) {}
