package com.lotteryapp.lottery.dto.batch.response;

public record CheckFailureResponse(Long ticketId, String errorCode, String message, boolean retryable) {}
