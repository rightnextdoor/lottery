package com.lotteryapp.lottery.dto.tier.response;

public record TierAnalysisMatrixResponse(TierAnalysisStatusResponse analysis, TierPoolResponse white,
                                        TierPoolResponse red) {}
