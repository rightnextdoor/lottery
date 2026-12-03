package com.lotteryapp.lottery.repository;

import com.lotteryapp.lottery.domain.gamemode.GameMode;
import com.lotteryapp.lottery.domain.gamemode.GameScope;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;
import java.util.Optional;

import java.util.List;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;

public interface GameModeRepository extends JpaRepository<GameMode, Long> {
    @Query("select g.id from GameMode g where g.lifecycle = com.lotteryapp.lottery.domain.gamemode.GameLifecycle.ACTIVE "
            + "and g.rules is not null and g.rules.formatStartDate is not null "
            + "and exists (select h.gameModeId from HistoryImportJob h where h.gameModeId = g.id "
            + "and h.formatVersion = g.formatVersion "
            + "and h.status = com.lotteryapp.lottery.domain.history.HistoryImportStatus.COMPLETE) "
            + "and (select count(a) from TierAnalysis a where a.gameModeId = g.id and a.formatVersion = g.formatVersion "
            + "and a.startDate = g.rules.formatStartDate and a.calculationVersion = 1 "
            + "and a.status <> :stale "
            + "and a.settingsRevision = coalesce((select s.revision from TierAssignmentSettings s where s.gameModeId = g.id), 0)) "
            + "< case when size(g.drawTimeSlots) = 0 then 1 else size(g.drawTimeSlots) end order by g.id")
    List<Long> findTierDefaultCandidates(com.lotteryapp.lottery.domain.numbers.tier.TierAnalysis.Status stale, Pageable pageable);

    @Query("select s.slotKey from GameMode g join g.drawTimeSlots s where g.id = :id order by s.slotKey")
    List<String> findTierSlotKeys(Long id);


    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select gm from GameMode gm where gm.id = :id")
    Optional<GameMode> findLockedById(@Param("id") Long id);

    boolean existsByModeKeyIgnoreCase(String modeKey);
    Optional<GameMode> findByModeKeyIgnoreCase(String modeKey);
    Optional<GameMode> findByOfficialIdentity(String officialIdentity);

    @Query("""
        select gm
        from GameMode gm left join gm.jurisdiction jurisdiction
        where (gm.scope = com.lotteryapp.lottery.domain.gamemode.GameScope.MULTI_STATE)
           or (gm.scope = com.lotteryapp.lottery.domain.gamemode.GameScope.STATE_ONLY
               and upper(jurisdiction.code) = upper(:stateCode))
        order by gm.displayName asc
    """)
    List<GameMode> findAvailableForState(@Param("stateCode") String stateCode);

    @Query("""
        select gm
        from GameMode gm left join gm.jurisdiction jurisdiction
        where (:scope is null or gm.scope = :scope)
          and (
               :stateCode is null
               or (gm.scope = com.lotteryapp.lottery.domain.gamemode.GameScope.MULTI_STATE)
               or (gm.scope = com.lotteryapp.lottery.domain.gamemode.GameScope.STATE_ONLY
                   and upper(jurisdiction.code) = upper(:stateCode))
          )
          and (
               :q is null
               or lower(gm.modeKey) like lower(concat('%', :q, '%'))
               or lower(gm.displayName) like lower(concat('%', :q, '%'))
          )
        order by gm.displayName asc
    """)
    Page<GameMode> search(
            @Param("q") String q,
            @Param("scope") GameScope scope,
            @Param("stateCode") String stateCode,
            Pageable pageable
    );
}
