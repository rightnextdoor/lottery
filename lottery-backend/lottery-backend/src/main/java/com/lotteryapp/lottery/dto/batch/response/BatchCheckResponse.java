package com.lotteryapp.lottery.dto.batch.response;

import java.time.LocalDate;
import java.util.List;
import lombok.Builder;

@Builder
public record BatchCheckResponse(Long batchId, String status, int ticketCount, int wonCount,
        LocalDate drawDate, String drawSlot, List<TicketCheckResponse> tickets,
        List<BatchCheckErrorResponse> errors) {}
