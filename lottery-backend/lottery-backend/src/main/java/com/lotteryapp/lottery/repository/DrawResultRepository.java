package com.lotteryapp.lottery.repository;

import com.lotteryapp.lottery.domain.draw.DrawResult;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface DrawResultRepository extends JpaRepository<DrawResult, Long> {
    @Query("select d from DrawResult d where d.gameMode.id = :game and d.formatVersion = :format "
            + "and d.drawDate between :start and :end order by d.drawDate desc, d.drawSlot asc")
    org.springframework.data.domain.Page<DrawResult> eligibleBatchDraws(Long game, long format, java.time.LocalDate start,
            java.time.LocalDate end, org.springframework.data.domain.Pageable pageable);

    interface NumberUsage {
        com.lotteryapp.lottery.domain.numbers.PoolType getPoolType();
        Integer getNumberValue();
        Long getOccurrences();
        LocalDate getLastDrawnDate();
    }
    @Query("select p.poolType as poolType, p.numberValue as numberValue, count(p) as occurrences, "
            + "max(d.drawDate) as lastDrawnDate from DrawResult d join d.picks p "
            + "where d.gameMode.id = :game and d.formatVersion = :format and d.drawDate <= :through "
            + "group by p.poolType, p.numberValue")
    List<NumberUsage> numberUsage(Long game, long format, LocalDate through);

    @Query("select d.id from DrawResult d where d.gameMode.id = :game and d.formatVersion = :format "
            + "and d.drawSlot = :slot and d.drawDate between :start and :end "
            + "and (:after is null or d.drawDate > :after) order by d.drawDate")
    List<Long> findTierPageIds(Long game, long format, String slot, LocalDate start,
                              LocalDate end, LocalDate after, Pageable pageable);

    @Query("select distinct d from DrawResult d left join fetch d.picks where d.id in :ids order by d.drawDate")
    List<DrawResult> findTierPageWithPicks(List<Long> ids);

    @Query("select max(d.drawDate) from DrawResult d where d.gameMode.id = :game and d.formatVersion = :format "
            + "and d.drawSlot = :slot and d.drawDate <= :end")
    LocalDate latestTierDrawDate(Long game, long format, String slot, LocalDate end);

    interface Identity {
        LocalDate getDrawDate();
        String getDrawSlot();
    }
    @Query("select d.drawDate as drawDate, d.drawSlot as drawSlot from DrawResult d "
            + "where d.gameMode.id = :gameModeId and d.formatVersion = :formatVersion "
            + "and d.drawDate between :start and :end")
    List<Identity> findIdentities(Long gameModeId, long formatVersion, LocalDate start, LocalDate end);

    List<DrawResult> findAllByGameModeIdAndDrawDateOrderByDrawTimeLocalAscDrawSlotAsc(Long gameModeId, LocalDate drawDate);

    Optional<DrawResult> findByGameModeIdAndDrawDateAndDrawSlot(Long gameModeId, LocalDate drawDate, String drawSlot);

    List<DrawResult> findAllByGameModeIdAndDrawSlot(Long gameModeId, String drawSlot);

    default Optional<DrawResult> findByGameModeIdAndDrawDate(Long gameModeId, LocalDate drawDate) {
        List<DrawResult> draws = findAllByGameModeIdAndDrawDateOrderByDrawTimeLocalAscDrawSlotAsc(gameModeId, drawDate);
        if (draws.size() > 1) {
            throw new com.lotteryapp.common.exception.BadRequestException(
                    "Multiple draws exist for this date. Select a draw time slot.", "DRAW_SLOT_REQUIRED", null);
        }
        return draws.stream().findFirst();
    }

    Optional<DrawResult> findTopByGameModeIdOrderByDrawDateDescDrawTimeLocalDescDrawSlotDesc(Long gameModeId);

    default Optional<DrawResult> findTopByGameModeIdOrderByDrawDateDesc(Long gameModeId) {
        return findTopByGameModeIdOrderByDrawDateDescDrawTimeLocalDescDrawSlotDesc(gameModeId);
    }

    @Query("select d from DrawResult d where d.gameMode.id = :gameModeId "
            + "order by d.drawDate desc, d.drawTimeLocal desc, d.drawSlot desc")
    List<DrawResult> findByGameModeIdOrderByDrawDateDesc(Long gameModeId, Pageable pageable);

    @Query("select d from DrawResult d where d.gameMode.id = :gameModeId "
            + "and d.drawDate between :start and :end order by d.drawDate, d.drawTimeLocal, d.drawSlot")
    List<DrawResult> findByGameModeIdAndDrawDateBetweenOrderByDrawDateAsc(
            Long gameModeId,
            LocalDate start,
            LocalDate end
    );
}
