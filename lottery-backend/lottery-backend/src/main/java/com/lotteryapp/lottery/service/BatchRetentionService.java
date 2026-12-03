package com.lotteryapp.lottery.service;

import com.lotteryapp.common.exception.BadRequestException;
import com.lotteryapp.lottery.domain.batch.SavedBatch;
import com.lotteryapp.lottery.dto.batch.request.*;
import com.lotteryapp.lottery.dto.batch.response.*;
import com.lotteryapp.lottery.repository.SavedBatchRepository;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.Instant;
import java.util.*;

@Service @RequiredArgsConstructor
public class BatchRetentionService {
    private final SavedBatchRepository batches;
    private final LegacyBatchCheckCleanupService legacy;
    private final EntityManager entities;

    @Transactional(readOnly = true)
    public BatchRetentionReviewResponse review(ReviewBatchRetentionRequest request) {
        if ((request.afterCreatedAt() == null) != (request.afterBatchId() == null))
            throw new BadRequestException("Supply both retention cursor fields, or neither");
        Instant now = Instant.now();
        var rows = request.afterCreatedAt() == null
                ? batches.findDueForRetention(now, PageRequest.of(0, request.resolvedSize() + 1))
                : batches.findDueForRetentionAfter(now, request.afterCreatedAt(), request.afterBatchId(),
                    PageRequest.of(0, request.resolvedSize() + 1));
        boolean more = rows.size() > request.resolvedSize();
        var visible = rows.stream().limit(request.resolvedSize()).toList();
        var entries = visible.stream().map(batch -> new BatchRetentionReviewResponse.Batch(
                new RetentionBatchReference(batch.getId(), batch.getRetentionRevision(), batch.getExpiresAt()),
                batch.getGameMode().getId(), batch.getName(), batch.getCreatedAt(), batch.getStatus().name())).toList();
        var last = visible.isEmpty() ? null : visible.get(visible.size() - 1);
        var cursor = more && last != null ? new BatchRetentionReviewResponse.Cursor(last.getCreatedAt(), last.getId()) : null;
        return new BatchRetentionReviewResponse(now, batches.countDueForRetention(now), more, cursor, entries);
    }

    @Transactional
    public BatchRetentionConfirmationResponse confirm(ConfirmBatchRetentionRequest request) {
        if (!Boolean.TRUE.equals(request.confirmDeletion()))
            throw new BadRequestException("Explicit confirmation is required before applying retention decisions");
        Map<Long, RetentionBatchReference> reviewed = new TreeMap<>();
        for (var reference : request.reviewedBatches()) {
            if (reviewed.putIfAbsent(reference.batchId(), reference) != null)
                throw new BadRequestException("A batch may appear only once in reviewedBatches");
        }
        Set<Long> keep = new HashSet<>(request.keepBatchIds());
        if (keep.size() != request.keepBatchIds().size()) throw new BadRequestException("keepBatchIds cannot contain duplicates");
        if (!reviewed.keySet().containsAll(keep)) throw new BadRequestException("Keep selections must belong to the reviewed batch set");
        List<Long> kept = new ArrayList<>(), deleted = new ArrayList<>();
        List<BatchRetentionConfirmationResponse.SkippedBatch> skipped = new ArrayList<>();
        Instant now = Instant.now();
        // Consistent ID lock order also serializes overlapping confirmations.
        for (var reference : reviewed.values()) {
            SavedBatch batch = batches.findLockedById(reference.batchId()).orElse(null);
            if (batch == null) { skipped.add(skip(reference.batchId(), "BATCH_NO_LONGER_EXISTS")); continue; }
            if (Boolean.TRUE.equals(batch.getKeepForever())) {
                skipped.add(skip(batch.getId(), "ALREADY_KEPT")); entities.detach(batch); continue;
            }
            if (batch.getRetentionRevision() != reference.retentionRevision()
                    || !Objects.equals(batch.getExpiresAt(), reference.expiresAt())) {
                skipped.add(skip(batch.getId(), "RETENTION_CHANGED_SINCE_REVIEW")); entities.detach(batch); continue;
            }
            if (batch.getExpiresAt() == null || batch.getExpiresAt().isAfter(now)) {
                skipped.add(skip(batch.getId(), "NOT_DUE_FOR_RETENTION")); entities.detach(batch); continue;
            }
            if (keep.contains(batch.getId())) {
                batch.setKeepForever(true); batch.setExpiresAt(null); batch.advanceRetentionRevision();
                kept.add(batch.getId());
                entities.flush(); entities.detach(batch);
            } else {
                legacy.deleteForBatch(batch.getId());
                deleted.add(batch.getId());
                batches.delete(batch);
                entities.flush();
            }
        }
        return new BatchRetentionConfirmationResponse(List.copyOf(kept), List.copyOf(deleted), List.copyOf(skipped));
    }

    private BatchRetentionConfirmationResponse.SkippedBatch skip(Long id, String reason) {
        return new BatchRetentionConfirmationResponse.SkippedBatch(id, reason);
    }
}
