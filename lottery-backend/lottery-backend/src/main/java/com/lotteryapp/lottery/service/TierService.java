package com.lotteryapp.lottery.service;

import com.lotteryapp.lottery.dto.common.ApiResponse;
import com.lotteryapp.lottery.dto.tier.request.*;
import com.lotteryapp.lottery.dto.tier.response.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service @RequiredArgsConstructor
public class TierService {
    private final TierAnalysisService analyses;
    public ApiResponse<TierAnalysisMatrixResponse> getTierMatrix(GetTierMatrixRequest request) {
        return ApiResponse.ok("Tier analysis loaded", analyses.matrix(request));
    }
    public ApiResponse<TierAnalysisListResponse> getTierList(GetTierListRequest request) {
        return ApiResponse.ok("Tier list loaded", analyses.list(request));
    }
}
