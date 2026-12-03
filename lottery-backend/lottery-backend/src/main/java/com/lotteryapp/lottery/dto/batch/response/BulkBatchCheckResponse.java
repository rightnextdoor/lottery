package com.lotteryapp.lottery.dto.batch.response;

import java.util.List;

public record BulkBatchCheckResponse(int batchCount, int successfulBatches, int partiallyCheckedBatches,
        int failedBatches, int successfulTickets, int failedTickets, List<BatchCheckResponse> batches) {}
