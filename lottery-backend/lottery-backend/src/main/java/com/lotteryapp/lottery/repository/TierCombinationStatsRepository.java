package com.lotteryapp.lottery.repository;

import com.lotteryapp.lottery.domain.numbers.tier.TierCombinationStats;
import org.springframework.data.jpa.repository.*;
import java.util.List;

public interface TierCombinationStatsRepository extends JpaRepository<TierCombinationStats, Long> {
    List<TierCombinationStats> findByAnalysisId(String analysisId);
    @Modifying @Query("delete from TierCombinationStats s where s.analysisId = :id")
    void deleteForAnalysis(String id);
    @Modifying @Query("delete from TierCombinationStats s where s.analysisId in (select a.id from TierAnalysis a where a.gameModeId = :game)")
    void deleteForGame(Long game);
}
