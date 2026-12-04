package com.lotteryapp.lottery.service;

import com.lotteryapp.common.exception.*;
import com.lotteryapp.lottery.domain.batch.*;
import com.lotteryapp.lottery.dto.batch.request.*;
import com.lotteryapp.lottery.dto.batch.response.*;
import com.lotteryapp.lottery.mapper.BatchMapper;
import com.lotteryapp.lottery.repository.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

@Service @RequiredArgsConstructor @Slf4j
public class BatchRetentionService {
    private final SavedBatchRepository batches;
    private final RetentionReviewRepository reviews;
    private final RetentionReviewEntryRepository entries;
    private final TicketRepository tickets;
    private final LegacyBatchCheckCleanupService legacy;
    private final BatchMapper mapper;
    private final PlatformTransactionManager transactions;
    private final ApplicationEventPublisher events;
    private final AtomicBoolean running = new AtomicBoolean();

    public record RetentionChanged() {}
    private record Decision(String name, RetentionErrorResponse error) {}

    @Scheduled(fixedDelay = 60000, initialDelay = 15000)
    public void maintain() {
        if (!running.compareAndSet(false, true)) return;
        try {
            try { inTransaction(() -> { discover(); return null; }); }
            catch (RuntimeException error) { log.warn("Retention discovery failed; existing reviews and retries will still be processed", error); }
            long after = 0;
            while (true) {
                final long boundary = after;
                var ids = inTransaction(() -> entries.activeIds(boundary, PageRequest.of(0, 100)));
                if (ids == null || ids.isEmpty()) break;
                for (var id : ids) {
                    try { inTransaction(() -> { reconcileEntry(id); return null; }); }
                    catch (RuntimeException error) { log.warn("Retention review refresh failed for batch {}", id, error); }
                }
                after = ids.get(ids.size() - 1);
            }
            var queued = inTransaction(() -> entries.dueRetries(Instant.now(), PageRequest.of(0, 100)));
            if (queued != null) for (var id : queued) deleteQueued(id);
            inTransaction(() -> { removeEmptyReviews(); return null; });
        } catch (RuntimeException error) {
            log.warn("Retention maintenance will resume on the next scheduled run", error);
        } finally { running.set(false); }
    }

    private void discover() {
        var candidates = batches.findUnreviewedRetention(Instant.now(), PageRequest.of(0, 100));
        if (candidates.isEmpty()) return;
        var review = new RetentionReview();
        review.setId(UUID.randomUUID().toString());
        review.setCreatedAt(Instant.now());
        reviews.save(review);
        for (var candidate : candidates) {
            var batch = batches.findLockedById(candidate.getId()).orElse(null);
            if (batch == null || !due(batch) || entries.existsById(batch.getId())) continue;
            var entry = new RetentionReviewEntry();
            entry.setBatchId(batch.getId());
            entry.setReviewId(review.getId());
            entry.setBatchName(batch.getName());
            entry.setCreatedAt(batch.getCreatedAt());
            entry.setRetentionRevision(batch.getRetentionRevision());
            entry.setExpiresAt(batch.getExpiresAt());
            entries.save(entry);
        }
        entries.flush();
        removeEmptyReviews();
        events.publishEvent(new RetentionChanged());
    }

    @Transactional(readOnly = true)
    public RetentionNotificationResponse notificationState() {
        var active = reviews.findAllByOrderByCreatedAtAsc().stream()
                .filter(review -> entries.existsByReviewId(review.getId())).toList();
        return new RetentionNotificationResponse(active.stream().anyMatch(review -> review.getOpenedAt() == null),
                active.stream().map(RetentionReview::getId).toList());
    }

    @Transactional
    public BatchRetentionReviewResponse review(ReviewBatchRetentionRequest request) {
        if ((request.afterCreatedAt() == null) != (request.afterBatchId() == null))
            throw new BadRequestException("Supply both retention cursor fields, or neither");
        ZoneId zone;
        try { zone = ZoneId.of(request.timeZoneId()); }
        catch (DateTimeException invalid) { throw new BadRequestException("Invalid user timezone"); }
        var review = reviews.lockById(request.reviewId()).orElseThrow(() -> new NotFoundException("Deletion review not found"));
        Instant now = Instant.now();
        var rows = entries.page(review.getId(), request.afterCreatedAt(), request.afterBatchId(),
                PageRequest.of(0, request.resolvedSize() + 1));
        boolean more = rows.size() > request.resolvedSize();
        var page = rows.stream().limit(request.resolvedSize()).toList();
        var counts = new HashMap<Long, Integer>();
        if (!page.isEmpty()) tickets.countForBatches(page.stream().map(RetentionReviewEntry::getBatchId).toList())
                .forEach(row -> counts.put(row.getBatchId(), Math.toIntExact(row.getTicketCount())));
        List<BatchRetentionReviewResponse.Item> items = new ArrayList<>();
        Instant midnight = now.atZone(zone).toLocalDate().plusDays(1).atStartOfDay(zone).toInstant();
        Instant minimum = now.plus(Duration.ofHours(1));
        Instant deadline = midnight.isAfter(minimum) ? midnight : minimum;
        for (var entry : page) {
            var batch = batches.findLockedById(entry.getBatchId()).orElse(null);
            if (batch == null || !matches(entry, batch)) { entries.delete(entry); continue; }
            if (entry.getDeletionDeadline() != null && !entry.getDeletionDeadline().isAfter(now)) {
                handoff(entry, now); continue;
            }
            if (entry.getDeletionDeadline() == null) entry.setDeletionDeadline(deadline);
            items.add(mapper.toRetentionItem(entry, batch, counts.getOrDefault(batch.getId(), 0)));
        }
        if (review.getOpenedAt() == null && !items.isEmpty()) {
            review.setOpenedAt(now);
            review.setTimeZoneId(zone.getId());
        }
        entries.flush();
        long total = entries.countByReviewIdAndQueuedFalse(review.getId());
        var last = page.isEmpty() ? null : page.get(page.size() - 1);
        var cursor = more && last != null ? new BatchRetentionReviewResponse.Cursor(last.getCreatedAt(), last.getBatchId()) : null;
        removeEmptyReview(review.getId());
        if (!items.isEmpty() || page.size() != items.size()) events.publishEvent(new RetentionChanged());
        return mapper.toRetentionReviewResponse(review.getId(), items, total, more, cursor, zone);
    }

    public BatchRetentionConfirmationResponse confirm(ConfirmBatchRetentionRequest request) {
        Set<Long> keep = new HashSet<>(request.keepBatchIds()), delete = new HashSet<>(request.deleteBatchIds());
        if (keep.size() != request.keepBatchIds().size() || delete.size() != request.deleteBatchIds().size())
            throw new BadRequestException("Retention selections cannot contain duplicate batch IDs");
        if (!Collections.disjoint(keep, delete)) throw new BadRequestException("Keep and delete lists must not overlap");
        if (keep.isEmpty() && delete.isEmpty()) throw new BadRequestException("Select at least one retention action");
        inTransaction(() -> {
            var review = reviews.lockById(request.reviewId()).orElseThrow(() -> new NotFoundException("Deletion review not found"));
            if (review.getOpenedAt() == null) throw new BadRequestException("Open the deletion review before confirming");
            return null;
        });
        List<String> kept = new ArrayList<>(), deleted = new ArrayList<>();
        List<RetentionErrorResponse> errors = new ArrayList<>();
        var selected = new TreeSet<Long>(); selected.addAll(keep); selected.addAll(delete);
        for (var id : selected) {
            String action = keep.contains(id) ? "KEEP" : "DELETE";
            try {
                var result = inTransaction(() -> apply(request.reviewId(), id, action));
                if (result.error() != null) errors.add(result.error());
                else if (action.equals("KEEP")) kept.add(result.name());
                else deleted.add(result.name());
            } catch (RuntimeException error) {
                errors.add(recordFailure(request.reviewId(), id, action, error));
            }
        }
        return mapper.toRetentionConfirmationResponse(request.reviewId(), kept, deleted, errors);
    }

    private Decision apply(String reviewId, Long id, String action) {
        reviews.lockById(reviewId).orElseThrow(() -> new BadRequestException("Review is no longer active"));
        var entry = entries.lockById(id).orElseThrow(() -> new BadRequestException("Batch is no longer in this review"));
        if (!Objects.equals(reviewId, entry.getReviewId()) || entry.isQueued())
            throw new BadRequestException("Batch does not belong to this active review");
        Instant now = Instant.now();
        if (entry.getDeletionDeadline() == null) throw new BadRequestException("View this batch before confirming its retention choice");
        var batch = batches.findLockedById(id).orElse(null);
        if (batch == null) {
            String name = entry.getBatchName(); entries.delete(entry); entries.flush(); removeEmptyReview(reviewId);
            events.publishEvent(new RetentionChanged());
            return new Decision(name, action.equals("DELETE") ? null
                    : retentionError(id, name, action, "Batch no longer exists", false));
        }
        if (!matches(entry, batch)) {
            entries.delete(entry); entries.flush(); removeEmptyReview(reviewId);
            events.publishEvent(new RetentionChanged());
            return new Decision(entry.getBatchName(), retentionError(id, entry.getBatchName(), action,
                    "Retention settings changed; this outdated review was removed", false));
        }
        if (!entry.getDeletionDeadline().isAfter(now)) {
            handoff(entry, now); entries.flush(); removeEmptyReview(reviewId);
            events.publishEvent(new RetentionChanged());
            return new Decision(entry.getBatchName(), retentionError(id, entry.getBatchName(), action,
                    "Review deadline passed; backend deletion is pending", false));
        }
        String name = batch.getName();
        if (action.equals("KEEP")) {
            batch.setKeepForever(true); batch.setExpiresAt(null); batch.advanceRetentionRevision();
        } else {
            legacy.deleteForBatch(id); batches.delete(batch);
        }
        entries.delete(entry); batches.flush(); entries.flush(); removeEmptyReview(reviewId);
        events.publishEvent(new RetentionChanged());
        return new Decision(name, null);
    }

    private RetentionErrorResponse recordFailure(String reviewId, Long id, String action, RuntimeException error) {
        String message = error.getMessage() == null ? "Retention action failed" : error.getMessage();
        message = message.substring(0, Math.min(message.length(), 2000));
        boolean retryable = !(error instanceof BadRequestException || error instanceof NotFoundException);
        final String reason = message;
        try {
            var saved = inTransaction(() -> {
                if (reviews.lockById(reviewId).isEmpty()) return null;
                var entry = entries.lockById(id).orElse(null);
                if (entry == null || !Objects.equals(reviewId, entry.getReviewId()) || entry.isQueued()) return null;
                entry.setRequestedAction(action); entry.setErrorMessage(reason); entry.setRetryable(retryable);
                return retentionError(id, entry.getBatchName(), action, reason, retryable);
            });
            if (saved != null) return saved;
        } catch (RuntimeException unavailable) {
            log.warn("Retention failure could not be stored for batch {}", id, unavailable);
        }
        return retentionError(id, null, action, reason, retryable);
    }

    private void reconcileEntry(Long id) {
        var current = entries.findById(id).orElse(null);
        if (current == null || current.getReviewId() == null) return;
        String reviewId = current.getReviewId();
        reviews.lockById(reviewId).orElseThrow();
        var entry = entries.lockById(id).orElse(null);
        if (entry == null || !Objects.equals(reviewId, entry.getReviewId())) return;
        var batch = batches.findLockedById(id).orElse(null);
        if (batch == null || !matches(entry, batch)) entries.delete(entry);
        else if (entry.getDeletionDeadline() != null && !entry.getDeletionDeadline().isAfter(Instant.now()))
            handoff(entry, Instant.now());
        else return;
        entries.flush(); removeEmptyReview(reviewId);
        events.publishEvent(new RetentionChanged());
    }

    private void handoff(RetentionReviewEntry entry, Instant now) {
        entry.setQueued(true); entry.setReviewId(null); entry.setRequestedAction("DELETE");
        entry.setNextAttemptAt(now);
    }

    private void deleteQueued(Long id) {
        try {
            inTransaction(() -> {
                var entry = entries.lockById(id).orElse(null);
                if (entry == null || !entry.isQueued()) return null;
                var batch = batches.findLockedById(id).orElse(null);
                if (batch != null && matches(entry, batch)) {
                    legacy.deleteForBatch(id); batches.delete(batch); batches.flush();
                }
                entries.delete(entry);
                return null;
            });
        } catch (RuntimeException failure) {
            try {
                inTransaction(() -> {
                    var entry = entries.lockById(id).orElse(null);
                    if (entry != null && entry.isQueued()) {
                        entry.setAttempts(Math.min(entry.getAttempts() + 1, 1000000));
                        entry.setNextAttemptAt(Instant.now().plus(Duration.ofMinutes(5)));
                        entry.setErrorMessage("Scheduled deletion failed; backend retry pending");
                        entry.setRetryable(true);
                    }
                    return null;
                });
            } catch (RuntimeException unavailable) { log.warn("Deletion retry state unavailable for batch {}", id, unavailable); }
            log.warn("Scheduled retention deletion will retry batch {}", id, failure);
        }
    }

    private boolean due(SavedBatch batch) {
        return !Boolean.TRUE.equals(batch.getKeepForever()) && batch.getExpiresAt() != null
                && !batch.getExpiresAt().isAfter(Instant.now());
    }

    private boolean matches(RetentionReviewEntry entry, SavedBatch batch) {
        return due(batch) && entry.getRetentionRevision() == batch.getRetentionRevision()
                && Objects.equals(entry.getExpiresAt(), batch.getExpiresAt());
    }

    private void removeEmptyReview(String id) {
        if (!entries.existsByReviewId(id)) reviews.deleteById(id);
    }

    private void removeEmptyReviews() {
        for (var review : reviews.findAllByOrderByCreatedAtAsc()) removeEmptyReview(review.getId());
    }

    private RetentionErrorResponse retentionError(Long id, String name, String action, String message, boolean retryable) {
        return RetentionErrorResponse.builder().batchId(id).batchName(name).action(action)
                .message(message).retryable(retryable).build();
    }

    private <T> T inTransaction(java.util.function.Supplier<T> action) {
        return new TransactionTemplate(transactions).execute(status -> action.get());
    }
}
