package com.lotteryapp.lottery.dto.ticketgen.response;

import java.util.List;

public record GeneratedSpecResultResponse(int specNumber, int ticketCount,
        boolean excludeLastDrawNumbers, List<GeneratedTicketResponse> tickets, List<String> warnings,
        Long mainCombinationId, Long bonusCombinationId, boolean favorFrequentlyDrawnNumbers) {}
