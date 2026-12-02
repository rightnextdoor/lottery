package com.lotteryapp.lottery.repository;

import com.lotteryapp.lottery.domain.draw.DrawResult;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface DrawResultRepository extends JpaRepository<DrawResult, Long> {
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
