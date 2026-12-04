package com.lotteryapp.lottery.dto.batch.response;

import lombok.Builder;
import java.time.*;

@Builder
public record BatchSummaryResponse(Long batchId, String batchName, String gameName,
        int ticketCount, LocalDate assignedDrawDate, Instant assignedDrawAt, String drawSlot) {}
