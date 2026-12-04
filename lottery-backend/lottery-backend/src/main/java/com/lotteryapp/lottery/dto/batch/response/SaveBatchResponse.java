package com.lotteryapp.lottery.dto.batch.response;

import lombok.Builder;
import java.util.List;

@Builder
public record SaveBatchResponse(BatchSummaryResponse batch, int requestedTicketCount,
        int savedTicketCount, int failedTicketCount, boolean hasFailures,
        List<SaveTicketFailureResponse> saveFailures) {}
