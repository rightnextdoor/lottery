package com.lotteryapp.lottery.repository;

import com.lotteryapp.lottery.domain.history.SynchronizationJob;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;
import jakarta.persistence.LockModeType;
import java.util.*;
import java.time.Instant;
import java.time.LocalDate;
import org.springframework.data.domain.Pageable;

public interface SynchronizationJobRepository extends JpaRepository<SynchronizationJob, String> {
    interface PublicationState {
        LocalDate getStartDate(); String getDrawSlot();
        com.lotteryapp.lottery.domain.source.SourceCapability getCapability();
        SynchronizationJob.Status getStatus(); Instant getNextAttemptAt(); Instant getDeadline(); String getMessage();
    }
    @Query("select j.startDate as startDate, j.drawSlot as drawSlot, j.capability as capability, j.status as status, "
            + "j.nextAttemptAt as nextAttemptAt, j.deadline as deadline, j.message as message from SynchronizationJob j "
            + "where j.gameModeId = :gameModeId and j.formatVersion = :version and j.kind = :kind order by j.startDate desc")
    List<PublicationState> findPublicationStates(@Param("gameModeId") Long gameModeId, @Param("version") long version,
            @Param("kind") SynchronizationJob.Kind kind, Pageable pageable);
    boolean existsByGameModeIdAndFormatVersionAndDerivedStateDirtyTrueAndStatusNot(Long gameModeId,
            long formatVersion, SynchronizationJob.Status status);
    interface Candidate { String getId(); Long getGameModeId(); }
    @Query("select j.id as id, j.gameModeId as gameModeId from SynchronizationJob j, GameMode g "
            + "where g.id = j.gameModeId and j.status in :statuses "
            + "and (j.nextAttemptAt is null or j.nextAttemptAt <= :now) "
            + "and (j.leaseUntil is null or j.leaseUntil <= :now) "
            + "and (g.dataLeaseUntil is null or g.dataLeaseUntil <= :now) order by j.nextAttemptAt asc")
    List<Candidate> findDue(@Param("statuses") Collection<SynchronizationJob.Status> statuses,
            @Param("now") Instant now, Pageable pageable);

    @Modifying
    @Query("update SynchronizationJob j set j.status = :cancelled, j.nextAttemptAt = null, j.leaseToken = null, j.leaseUntil = null, "
            + "j.message = 'Game or rule format changed' where j.gameModeId = :gameModeId and j.status <> :complete "
            + "and j.status <> :cancelled and (:inactive = true or j.formatVersion <> :version)")
    void cancelObsolete(@Param("gameModeId") Long gameModeId, @Param("version") long version, @Param("inactive") boolean inactive,
            @Param("cancelled") SynchronizationJob.Status cancelled, @Param("complete") SynchronizationJob.Status complete);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select j from SynchronizationJob j where j.id = :id")
    Optional<SynchronizationJob> findLocked(@Param("id") String id);
    List<SynchronizationJob> findByGameModeIdOrderByStartDateDesc(Long gameModeId);
    void deleteByGameModeId(Long gameModeId);
}
