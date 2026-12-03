package com.lotteryapp.lottery.domain.batch.generator;

import com.lotteryapp.lottery.domain.group.TicketGroup;
import com.lotteryapp.lottery.domain.numbers.PoolType;

import java.util.Set;
import java.util.Map;
import com.lotteryapp.lottery.domain.gamemode.PlayType;
import com.lotteryapp.lottery.domain.numbers.tier.TierCombination;

public record GeneratorSpec(
        int ticketCount,
        TicketGroup whiteGroup,
        TicketGroup redGroup,
        boolean excludeLastDrawNumbers,
        Set<Integer> excludedWhiteNumbers,
        Set<Integer> excludedRedNumbers,
        TierCombination mainCombination,
        TierCombination bonusCombination,
        Map<PlayType, Integer> playTypeCounts
) {
    public GeneratorSpec {
        if (ticketCount <= 0) throw new IllegalArgumentException("ticketCount must be > 0");
        if (excludedWhiteNumbers == null) excludedWhiteNumbers = Set.of();
        if (excludedRedNumbers == null) excludedRedNumbers = Set.of();
        if (playTypeCounts == null) playTypeCounts = Map.of();
    }

    public GeneratorSpec(int count, TicketGroup white, TicketGroup red, boolean exclude,
                         Set<Integer> excludedWhite, Set<Integer> excludedRed) {
        this(count, white, red, exclude, excludedWhite, excludedRed, null, null, Map.of());
    }

    public TierCombination combinationFor(PoolType pool) {
        return pool == PoolType.WHITE ? mainCombination : bonusCombination;
    }

    public Set<Integer> excludedFor(PoolType poolType) {
        return poolType == PoolType.WHITE ? excludedWhiteNumbers : excludedRedNumbers;
    }

    public TicketGroup groupFor(PoolType poolType) {
        return poolType == PoolType.WHITE ? whiteGroup : redGroup;
    }

    public Long whiteGroupId() {
        return whiteGroup == null ? null : whiteGroup.getId();
    }

    public Long redGroupId() {
        return redGroup == null ? null : redGroup.getId();
    }
}
