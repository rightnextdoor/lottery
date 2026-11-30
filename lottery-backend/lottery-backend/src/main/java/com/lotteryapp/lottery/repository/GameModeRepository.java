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

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select gm from GameMode gm where gm.id = :id")
    Optional<GameMode> findLockedById(@Param("id") Long id);

    boolean existsByModeKeyIgnoreCase(String modeKey);
    Optional<GameMode> findByModeKeyIgnoreCase(String modeKey);

    @Query("""
        select gm
        from GameMode gm left join gm.jurisdiction jurisdiction
        where (gm.scope = com.lotteryapp.lottery.domain.gamemode.GameScope.MULTI_STATE
               and (gm.availableStateCodes is empty or upper(:stateCode) member of gm.availableStateCodes))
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
               or (gm.scope = com.lotteryapp.lottery.domain.gamemode.GameScope.MULTI_STATE
                   and (gm.availableStateCodes is empty or upper(:stateCode) member of gm.availableStateCodes))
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
