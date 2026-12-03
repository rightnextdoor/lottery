package com.lotteryapp.lottery.dto.tier.response;

import com.lotteryapp.lottery.dto.numberball.response.NumberBallResponse;
import java.util.List;

public record TierAnalysisListResponse(TierAnalysisStatusResponse analysis, List<NumberBallResponse> numbers) {}
