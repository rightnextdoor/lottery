package com.lotteryapp.lottery.repository;

import com.lotteryapp.lottery.domain.gamemode.RuleChange;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import java.time.LocalDate;
import java.util.List;

public interface RuleChangeRepository extends JpaRepository<RuleChange, Long> {
    List<RuleChange> findByGameModeIdAndStatusOrderByEffectiveDateAsc(Long gameModeId, RuleChange.Status status);
    List<RuleChange> findByGameModeIdOrderByCreatedAtDesc(Long gameModeId);

    @Query("select distinct c.gameMode.id from RuleChange c where c.status = :status and c.effectiveDate <= :date")
    List<Long> findDueGameIds(RuleChange.Status status, LocalDate date);
}
