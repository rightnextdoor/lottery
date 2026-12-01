package com.lotteryapp.lottery.repository;

import com.lotteryapp.lottery.domain.source.Source;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;

import java.util.List;

public interface SourceRepository extends JpaRepository<Source, Long> {
    Optional<Source> findByEndpointKey(String endpointKey);

    List<Source> findByStateCodeIgnoreCaseAndGameModeIdAndParserKeyAndUrlTemplate(
            String stateCode, Long gameModeId, String parserKey, String urlTemplate);

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("select s from Source s where s.id = :id")
    Optional<Source> findLockedById(@org.springframework.data.repository.query.Param("id") Long id);
    boolean existsByGameModeId(Long gameModeId);

    @org.springframework.data.jpa.repository.Query("select s from Source s where s.stateCode in :stateCodes "
            + "and s.gameModeId = :gameModeId and s.enabled = :enabled order by s.priority asc, s.id asc")
    List<Source> findByStateCodeInAndGameModeIdAndEnabledOrderByPriorityAsc(
            @org.springframework.data.repository.query.Param("stateCodes") List<String> stateCodes,
            @org.springframework.data.repository.query.Param("gameModeId") Long gameModeId,
            @org.springframework.data.repository.query.Param("enabled") boolean enabled
    );

    // add these to match SourceService calls
    Page<Source> findByStateCodeIgnoreCaseAndGameModeIdAndEnabled(String stateCode, Long gameModeId, Boolean enabled, Pageable pageable);
    Page<Source> findByStateCodeIgnoreCaseAndGameModeId(String stateCode, Long gameModeId, Pageable pageable);
    Page<Source> findByStateCodeIgnoreCaseAndEnabled(String stateCode, Boolean enabled, Pageable pageable);
    Page<Source> findByGameModeIdAndEnabled(Long gameModeId, Boolean enabled, Pageable pageable);
    Page<Source> findByStateCodeIgnoreCase(String stateCode, Pageable pageable);
    Page<Source> findByGameModeId(Long gameModeId, Pageable pageable);
    Page<Source> findByEnabled(Boolean enabled, Pageable pageable);
}
