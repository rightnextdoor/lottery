package com.lotteryapp.lottery.dto.batch.response;

public record TicketCheckResponse(Long ticketId, Integer specNumber, Integer ticketNumber, String label,
        Integer mainMatches, Integer bonusMatches, CheckFailureResponse error) {}
