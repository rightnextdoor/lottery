package com.lotteryapp.lottery.repository;

import com.lotteryapp.lottery.domain.batch.SavedBatch;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SavedBatchRepository extends JpaRepository<SavedBatch, Long>, org.springframework.data.jpa.repository.JpaSpecificationExecutor<SavedBatch> {
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("select b from SavedBatch b where b.id = :id")
    java.util.Optional<SavedBatch> findLockedById(@org.springframework.data.repository.query.Param("id") Long id);
    @org.springframework.data.jpa.repository.Query("select b.id from SavedBatch b where b.id > :after and (b.assignmentInitialized = false or (b.checkStatus in :statuses and b.invalidRulesChanged = false and b.gameRemoved = false and b.mergeConflict = false)) order by b.id")
    java.util.List<Long> scanIds(Long after, java.util.Collection<com.lotteryapp.lottery.domain.batch.BatchStatus> statuses, Pageable pageable);
    @org.springframework.data.jpa.repository.Query("select b.gameMode.id from SavedBatch b where b.id = :id")
    java.util.Optional<Long> gameIdForBatch(Long id);
    @org.springframework.data.jpa.repository.Query("select count(b) > 0 from SavedBatch b where b.checkStatus = com.lotteryapp.lottery.domain.batch.BatchStatus.NEEDS_CHECKING and b.invalidRulesChanged = false and b.gameRemoved = false and b.mergeConflict = false and (b.notificationSeen = false or b.notificationSeen is null)")
    boolean hasUnseenReadyBatches();

    @org.springframework.data.jpa.repository.Modifying(flushAutomatically = true)
    @org.springframework.data.jpa.repository.Query("update SavedBatch b set b.notificationSeen = true where b.id in :ids and b.checkStatus = com.lotteryapp.lottery.domain.batch.BatchStatus.NEEDS_CHECKING and (b.notificationSeen = false or b.notificationSeen is null)")
    int markNotificationSeen(java.util.Collection<Long> ids);
    java.util.List<SavedBatch> findAllByGameModeId(Long gameModeId);

    @org.springframework.data.jpa.repository.Query("select b from SavedBatch b where b.keepForever = false and b.expiresAt <= :now and not exists (select e.batchId from RetentionReviewEntry e where e.batchId = b.id) order by b.createdAt, b.id")
    java.util.List<SavedBatch> findUnreviewedRetention(java.time.Instant now, Pageable pageable);

    Page<SavedBatch> findByGameMode_Id(Long gameModeId, Pageable pageable);
}
