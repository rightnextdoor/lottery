package com.lotteryapp.lottery.dto.batch.response;

import java.time.LocalDate;
import java.util.List;

public record BatchCheckResponse(Long batchId, LocalDate drawDate, String drawSlot, boolean assignedDraw,
        String status, int ticketCount, int successfulTickets, int failedTickets,
        boolean statePersisted, String resultOrigin, boolean hasConflict, String prizeReference,
        List<TicketCheckResponse> tickets, List<CheckFailureResponse> errors) {}
