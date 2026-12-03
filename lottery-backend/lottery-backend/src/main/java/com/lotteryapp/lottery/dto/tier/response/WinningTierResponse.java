package com.lotteryapp.lottery.dto.tier.response;

import com.lotteryapp.lottery.domain.numbers.*;

public record WinningTierResponse(PoolType poolType, int position, int numberValue, Tier tier) {}
