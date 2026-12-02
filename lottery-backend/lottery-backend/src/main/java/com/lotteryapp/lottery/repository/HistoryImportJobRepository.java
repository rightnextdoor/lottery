package com.lotteryapp.lottery.repository;

import com.lotteryapp.lottery.domain.history.HistoryImportJob;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;
import java.util.Optional;

public interface HistoryImportJobRepository extends JpaRepository<HistoryImportJob, Long> {
    @Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select j from HistoryImportJob j where j.gameModeId = :id")
    Optional<HistoryImportJob> findLocked(@Param("id") Long id);
}

