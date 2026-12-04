package com.lotteryapp.lottery.dto.batch.response;

import lombok.Builder;
import java.time.Instant;
import java.util.List;

@Builder
public record BatchRetentionReviewResponse(String reviewId, String message, List<Item> items,
        long totalItems, boolean hasNext, Cursor nextCursor) {
    public record Cursor(Instant afterCreatedAt, Long afterBatchId) {}
    @Builder
    public record Item(Long batchId, String batchName, String gameName, int ticketCount,
            Instant createdAt, Instant deletionDeadline, RetentionErrorResponse error) {}
}
