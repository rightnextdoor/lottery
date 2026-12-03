package com.lotteryapp.lottery.repository;

import com.lotteryapp.lottery.domain.numbers.tier.DrawTierSnapshot;
import org.springframework.data.domain.*;
import org.springframework.data.jpa.repository.*;
import java.time.LocalDate;
import java.util.*;

public interface DrawTierSnapshotRepository extends JpaRepository<DrawTierSnapshot, Long> {
    Optional<DrawTierSnapshot> findTopByAnalysisIdAndDrawDateLessThanEqualAndCheckpointJsonIsNotNullOrderByDrawDateDesc(
            String analysisId, LocalDate end);
    Optional<DrawTierSnapshot> findTopByAnalysisIdAndDrawDateLessThanAndCheckpointJsonIsNotNullOrderByDrawDateDesc(
            String analysisId, LocalDate end);
    Optional<DrawTierSnapshot> findTopByAnalysisIdAndDrawDateLessThanOrderByDrawDateDesc(String analysisId, LocalDate end);
    List<DrawTierSnapshot> findByAnalysisIdAndDrawDateBetweenOrderByDrawDateAsc(
            String analysisId, LocalDate start, LocalDate end, Pageable pageable);
    Page<DrawTierSnapshot> findByAnalysisIdAndDrawDateLessThanEqual(
            String analysisId, LocalDate end, Pageable pageable);
    long countByAnalysisIdAndDrawDateLessThanEqual(String analysisId, LocalDate end);

    interface Frequency { Long getCombinationId(); long getOccurrences(); }
    @Query("select s.mainCombinationId as combinationId, count(s) as occurrences from DrawTierSnapshot s "
            + "where s.analysisId = :id and s.drawDate <= :end group by s.mainCombinationId")
    List<Frequency> mainFrequencies(String id, LocalDate end);
    @Query("select s.bonusCombinationId as combinationId, count(s) as occurrences from DrawTierSnapshot s "
            + "where s.analysisId = :id and s.drawDate <= :end and s.bonusCombinationId is not null group by s.bonusCombinationId")
    List<Frequency> bonusFrequencies(String id, LocalDate end);
    @Query("select s.mainCombinationId as combinationId, count(s) as occurrences from DrawTierSnapshot s "
            + "where s.analysisId = :id and s.drawDate >= :start group by s.mainCombinationId")
    List<Frequency> mainFrequenciesFrom(String id, LocalDate start);
    @Query("select s.bonusCombinationId as combinationId, count(s) as occurrences from DrawTierSnapshot s "
            + "where s.analysisId = :id and s.drawDate >= :start and s.bonusCombinationId is not null group by s.bonusCombinationId")
    List<Frequency> bonusFrequenciesFrom(String id, LocalDate start);
    @Modifying @Query("delete from DrawTierSnapshot s where s.analysisId = :id and s.drawDate >= :start")
    void deleteSuffix(String id, LocalDate start);
    @Modifying @Query("delete from DrawTierSnapshot s where s.analysisId = :id")
    void deleteForAnalysis(String id);
    @Modifying @Query("delete from DrawTierSnapshot s where s.analysisId in (select a.id from TierAnalysis a where a.gameModeId = :game)")
    void deleteForGame(Long game);
}
