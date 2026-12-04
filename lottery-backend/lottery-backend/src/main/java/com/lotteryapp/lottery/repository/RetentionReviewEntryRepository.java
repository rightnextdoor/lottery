package com.lotteryapp.lottery.repository;

import com.lotteryapp.lottery.domain.batch.RetentionReviewEntry;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.domain.Pageable;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.*;

public interface RetentionReviewEntryRepository extends JpaRepository<RetentionReviewEntry, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from RetentionReviewEntry e where e.batchId = :id")
    Optional<RetentionReviewEntry> lockById(Long id);

    @Query("select e from RetentionReviewEntry e where e.reviewId = :review and e.queued = false and (:afterCreated is null or e.createdAt > :afterCreated or (e.createdAt = :afterCreated and e.batchId > :afterId)) order by e.createdAt, e.batchId")
    List<RetentionReviewEntry> page(String review, Instant afterCreated, Long afterId, Pageable pageable);

    long countByReviewIdAndQueuedFalse(String review);
    boolean existsByReviewId(String review);

    @Query("select e.batchId from RetentionReviewEntry e where e.queued = true and e.nextAttemptAt <= :now order by e.nextAttemptAt, e.batchId")
    List<Long> dueRetries(Instant now, Pageable pageable);

    @Query("select e.batchId from RetentionReviewEntry e where e.reviewId is not null and e.batchId > :after order by e.batchId")
    List<Long> activeIds(Long after, Pageable pageable);
}
