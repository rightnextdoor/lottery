package com.lotteryapp.lottery.repository;

import com.lotteryapp.lottery.domain.batch.SavedBatch;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SavedBatchRepository extends JpaRepository<SavedBatch, Long> {
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("select b from SavedBatch b where b.id = :id")
    java.util.Optional<SavedBatch> findLockedById(@org.springframework.data.repository.query.Param("id") Long id);
    java.util.List<SavedBatch> findAllByGameModeId(Long gameModeId);

    Page<SavedBatch> findByGameMode_Id(Long gameModeId, Pageable pageable);
}
