package com.lotteryapp.lottery.dto.tier.response;

import java.util.List;

public record TierCombinationsResponse(Long gameModeId, List<TierCombinationResponse> main,
                                       List<TierCombinationResponse> bonus) {}
