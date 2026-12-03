package com.lotteryapp.lottery.dto.tier.response;

import java.util.List;

public record TierCombinationStatisticsResponse(Long gameModeId, TierAnalysisStatusResponse analysis,
        List<TierCombinationStatisticResponse> main, List<TierCombinationStatisticResponse> bonus) {}
