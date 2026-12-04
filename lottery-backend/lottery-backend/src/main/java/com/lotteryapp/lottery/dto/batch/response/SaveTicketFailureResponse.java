package com.lotteryapp.lottery.dto.batch.response;

public record SaveTicketFailureResponse(Integer specNumber, Integer ticketNumber, String errorCode, String message) {}
