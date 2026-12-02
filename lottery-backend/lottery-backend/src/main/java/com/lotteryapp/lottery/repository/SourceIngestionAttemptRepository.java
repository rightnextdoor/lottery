package com.lotteryapp.lottery.repository;

import com.lotteryapp.lottery.domain.source.SourceIngestionAttempt;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SourceIngestionAttemptRepository extends JpaRepository<SourceIngestionAttempt, Long> {
    Optional<SourceIngestionAttempt> findTopBySourceIdOrderByCreatedAtDesc(Long sourceId);
}
