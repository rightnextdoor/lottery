package com.lotteryapp.lottery.repository;

import com.lotteryapp.lottery.domain.numbers.tier.TierAnalysis;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.*;
import java.time.Instant;
import java.util.*;

public interface TierAnalysisRepository extends JpaRepository<TierAnalysis, String> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from TierAnalysis a where a.id = :id")
    Optional<TierAnalysis> findLockedById(String id);

    @Query("select a.id from TierAnalysis a where a.status in :statuses and "
            + "(a.nextAttemptAt is null or a.nextAttemptAt <= :now) and "
            + "(a.leaseUntil is null or a.leaseUntil <= :now) order by a.nextAttemptAt, a.id")
    List<String> findDue(Collection<TierAnalysis.Status> statuses, Instant now, Pageable pageable);

    @Query("select a.gameModeId from TierAnalysis a where a.id = :id")
    Optional<Long> findGameId(String id);

    List<TierAnalysis> findByGameModeIdAndFormatVersionOrderById(Long gameModeId, long formatVersion);

    @Query("select distinct a.gameModeId from TierAnalysis a where a.gameModeId > :after order by a.gameModeId")
    List<Long> findMaintenanceGameIds(Long after, Pageable pageable);

    @Modifying
    @Query("delete from TierAnalysis a where a.gameModeId = :gameModeId")
    void deleteForGame(Long gameModeId);
}
