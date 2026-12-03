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
    long countByCheckStatusAndInvalidRulesChangedFalseAndGameRemovedFalseAndMergeConflictFalse(com.lotteryapp.lottery.domain.batch.BatchStatus status);
    java.util.List<SavedBatch> findAllByGameModeId(Long gameModeId);

    @org.springframework.data.jpa.repository.Query("select b from SavedBatch b where b.keepForever = false and b.expiresAt <= :now order by b.createdAt asc, b.id asc")
    java.util.List<SavedBatch> findDueForRetention(java.time.Instant now, Pageable pageable);

    @org.springframework.data.jpa.repository.Query("select b from SavedBatch b where b.keepForever = false and b.expiresAt <= :now "
            + "and (b.createdAt > :afterCreatedAt or (b.createdAt = :afterCreatedAt and b.id > :afterBatchId)) order by b.createdAt asc, b.id asc")
    java.util.List<SavedBatch> findDueForRetentionAfter(java.time.Instant now, java.time.Instant afterCreatedAt, Long afterBatchId, Pageable pageable);

    @org.springframework.data.jpa.repository.Query("select count(b) from SavedBatch b where b.keepForever = false and b.expiresAt <= :now")
    long countDueForRetention(java.time.Instant now);

    Page<SavedBatch> findByGameMode_Id(Long gameModeId, Pageable pageable);
}
