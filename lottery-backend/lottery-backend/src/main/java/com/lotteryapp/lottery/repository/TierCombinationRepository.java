package com.lotteryapp.lottery.repository;

import com.lotteryapp.lottery.domain.numbers.tier.TierCombination;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface TierCombinationRepository extends JpaRepository<TierCombination, Long> {
    List<TierCombination> findByPickCountOrderByHotCountDescMidCountDesc(int pickCount);
}
