package com.lotteryapp.lottery.repository;

import com.lotteryapp.lottery.domain.draw.DrawConflict;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDate;
import java.util.Optional;

public interface DrawConflictRepository extends JpaRepository<DrawConflict, Long> {
    @org.springframework.data.jpa.repository.Query("select c.gameModeId from DrawConflict c where c.id = :id")
    Optional<Long> findGameModeIdForConflict(@org.springframework.data.repository.query.Param("id") Long id);
    long countByGameModeIdAndDecisionAndAcknowledgedFalse(Long gameModeId,
            com.lotteryapp.lottery.domain.draw.ConflictDecision decision);
    Page<DrawConflict> findByGameModeIdAndDecisionAndAcknowledgedFalseOrderByDrawDateDesc(Long gameModeId,
            com.lotteryapp.lottery.domain.draw.ConflictDecision decision, Pageable pageable);
    java.util.List<DrawConflict> findAllByGameModeId(Long gameModeId);

    Optional<DrawConflict> findByDrawResultId(Long drawResultId);

    Optional<DrawConflict> findByGameModeIdAndDrawDate(Long gameModeId, LocalDate drawDate);

    long countByGameModeId(Long gameModeId);

    Page<DrawConflict> findByGameModeIdOrderByDrawDateDesc(Long gameModeId, Pageable pageable);
}
