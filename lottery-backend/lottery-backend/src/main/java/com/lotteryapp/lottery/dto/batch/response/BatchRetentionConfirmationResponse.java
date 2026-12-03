package com.lotteryapp.lottery.dto.batch.response;

import java.util.List;

public record BatchRetentionConfirmationResponse(List<Long> keptBatchIds, List<Long> deletedBatchIds,
        List<SkippedBatch> skippedBatches) {
    public record SkippedBatch(Long batchId, String reason) {}
}
