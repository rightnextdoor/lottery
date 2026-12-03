package com.lotteryapp.lottery.dto.batch.response;

import com.lotteryapp.lottery.dto.batch.request.RetentionBatchReference;
import java.time.Instant;
import java.util.List;

public record BatchRetentionReviewResponse(Instant reviewedAt, long totalDue, boolean hasNext,
        Cursor nextCursor, List<Batch> batches) {
    public record Cursor(Instant afterCreatedAt, Long afterBatchId) {}
    public record Batch(RetentionBatchReference reference, Long gameModeId, String name,
            Instant createdAt, String status) {}
}
