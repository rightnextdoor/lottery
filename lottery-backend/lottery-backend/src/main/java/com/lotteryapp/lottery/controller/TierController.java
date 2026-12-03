package com.lotteryapp.lottery.controller;

import com.lotteryapp.lottery.dto.common.ApiResponse;
import com.lotteryapp.lottery.dto.tier.request.GetTierListRequest;
import com.lotteryapp.lottery.dto.tier.request.GetTierMatrixRequest;
import com.lotteryapp.lottery.dto.tier.request.UpdateTierRangeRequest;
import com.lotteryapp.lottery.dto.tier.response.UpdateTierRangeResponse;
import com.lotteryapp.lottery.service.TierService;
import com.lotteryapp.lottery.service.TierConfigurationService;
import com.lotteryapp.lottery.dto.tier.request.GetTierConfigurationRequest;
import com.lotteryapp.lottery.dto.tier.request.ReplaceTierSettingsRequest;
import com.lotteryapp.lottery.dto.tier.response.TierSettingsResponse;
import com.lotteryapp.lottery.dto.tier.request.TierAnalysisRequest;
import com.lotteryapp.lottery.dto.tier.response.TierAnalysisMatrixResponse;
import com.lotteryapp.lottery.dto.tier.response.TierAnalysisListResponse;
import com.lotteryapp.lottery.dto.tier.response.TierAnalysisStatusResponse;
import com.lotteryapp.lottery.dto.tier.response.TierHistoryResponse;
import com.lotteryapp.lottery.dto.tier.response.TierCombinationStatisticsResponse;
import com.lotteryapp.lottery.service.TierAnalysisService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;


@RestController
@RequiredArgsConstructor
@RequestMapping("/api/tier")
public class TierController {

    private final TierService tierService;
    private final TierConfigurationService tierConfigurationService;
    private final TierAnalysisService tierAnalyses;

    @PostMapping("/combinations")
    public ApiResponse<TierCombinationStatisticsResponse> combinations(
            @Valid @RequestBody TierAnalysisRequest request) {
        return ApiResponse.ok("Tier combinations loaded", tierAnalyses.combinations(request));
    }

    @PostMapping("/analysis/status")
    public ApiResponse<TierAnalysisStatusResponse> analysisStatus(@Valid @RequestBody TierAnalysisRequest request) {
        return ApiResponse.ok("Tier analysis status loaded", tierAnalyses.status(request));
    }

    @PostMapping("/history")
    public ApiResponse<TierHistoryResponse> history(@Valid @RequestBody TierAnalysisRequest request) {
        return ApiResponse.ok("Pre-draw tier history loaded", tierAnalyses.history(request));
    }

    @PostMapping("/settings")
    public ApiResponse<TierSettingsResponse> settings(
            @Valid @RequestBody GetTierConfigurationRequest request) {
        return ApiResponse.ok("Tier assignment settings loaded", tierConfigurationService.readSettings(request.gameModeId()));
    }

    @PostMapping("/settings/update")
    public ApiResponse<TierSettingsResponse> updateSettings(
            @Valid @RequestBody ReplaceTierSettingsRequest request) {
        return ApiResponse.ok("Tier assignment settings saved", tierConfigurationService.replaceSettings(request));
    }

    @PostMapping("/get-all")
    public ApiResponse<TierAnalysisMatrixResponse> getAll(@Valid @RequestBody GetTierMatrixRequest request) {
        return tierService.getTierMatrix(request);
    }

    @PostMapping("/get-one")
    public ApiResponse<TierAnalysisListResponse> getOne(@Valid @RequestBody GetTierListRequest request) {
        return tierService.getTierList(request);
    }

    @PostMapping("/update-range")
    public ApiResponse<UpdateTierRangeResponse> updateRange(@RequestBody UpdateTierRangeRequest request) {
        return tierService.updateTierRange(request);
    }
}
