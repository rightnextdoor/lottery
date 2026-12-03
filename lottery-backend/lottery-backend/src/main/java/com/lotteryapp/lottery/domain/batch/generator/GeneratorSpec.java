package com.lotteryapp.lottery.domain.batch.generator;

import com.lotteryapp.lottery.domain.gamemode.PlayType;
import com.lotteryapp.lottery.domain.numbers.tier.TierCombination;
import java.util.Map;

public record GeneratorSpec(int ticketCount, TierCombination mainCombination, TierCombination bonusCombination,
                            Map<PlayType, Integer> playTypeCounts) {
    public GeneratorSpec {
        if (ticketCount < 1) throw new IllegalArgumentException("ticketCount must be positive");
        if (playTypeCounts == null) playTypeCounts = Map.of();
    }
}
