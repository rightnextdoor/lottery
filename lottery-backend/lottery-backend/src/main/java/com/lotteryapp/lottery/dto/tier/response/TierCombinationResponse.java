package com.lotteryapp.lottery.dto.tier.response;

import com.lotteryapp.lottery.domain.numbers.tier.TierCombination;

public record TierCombinationResponse(Long id, int pickCount, int hotCount, int midCount, int coldCount) {
    public static TierCombinationResponse from(TierCombination combination) {
        return new TierCombinationResponse(combination.getId(), combination.getPickCount(),
                combination.getHotCount(), combination.getMidCount(), combination.getColdCount());
    }
}
