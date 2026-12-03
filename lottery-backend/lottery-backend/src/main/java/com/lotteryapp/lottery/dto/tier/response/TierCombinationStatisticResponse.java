package com.lotteryapp.lottery.dto.tier.response;

import java.math.BigDecimal;

public record TierCombinationStatisticResponse(Long id, int pickCount, int hotCount, int midCount,
        int coldCount, Long occurrences, Long totalDraws, BigDecimal percentage) {}
