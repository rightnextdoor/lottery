package com.lotteryapp.lottery.repository;

import com.lotteryapp.lottery.domain.source.SourceSeedSuppression;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SourceSeedSuppressionRepository extends JpaRepository<SourceSeedSuppression, String> {
}
