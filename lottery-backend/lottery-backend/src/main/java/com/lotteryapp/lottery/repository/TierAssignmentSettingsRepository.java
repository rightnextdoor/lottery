package com.lotteryapp.lottery.repository;

import com.lotteryapp.lottery.domain.numbers.tier.TierAssignmentSettings;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TierAssignmentSettingsRepository extends JpaRepository<TierAssignmentSettings, Long> {
}
