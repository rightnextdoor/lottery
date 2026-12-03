package com.lotteryapp.lottery.controller;

import com.lotteryapp.lottery.dto.common.ApiResponse;
import com.lotteryapp.lottery.dto.numberball.response.NumberBallResponse;
import com.lotteryapp.lottery.dto.tier.request.GetTierListRequest;
import com.lotteryapp.lottery.dto.tier.request.GetTierMatrixRequest;
import com.lotteryapp.lottery.dto.tier.request.UpdateTierRangeRequest;
import com.lotteryapp.lottery.dto.tier.response.TierMatrixResponse;
import com.lotteryapp.lottery.dto.tier.response.UpdateTierRangeResponse;
import com.lotteryapp.lottery.service.TierService;
import com.lotteryapp.lottery.service.TierConfigurationService;
import com.lotteryapp.lottery.dto.tier.request.GetTierConfigurationRequest;
import com.lotteryapp.lottery.dto.tier.request.ReplaceTierSettingsRequest;
import com.lotteryapp.lottery.dto.tier.response.TierCombinationsResponse;
import com.lotteryapp.lottery.dto.tier.response.TierSettingsResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/tier")
public class TierController {

    private final TierService tierService;
    private final TierConfigurationService tierConfigurationService;

    @PostMapping("/combinations")
    public ApiResponse<TierCombinationsResponse> combinations(
            @Valid @RequestBody GetTierConfigurationRequest request) {
        return ApiResponse.ok("Tier combinations loaded", tierConfigurationService.combinations(request.gameModeId()));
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
    public ApiResponse<TierMatrixResponse> getAll(@RequestBody GetTierMatrixRequest request) {
        return tierService.getTierMatrix(request);
    }

    @PostMapping("/get-one")
    public ApiResponse<List<NumberBallResponse>> getOne(@RequestBody GetTierListRequest request) {
        return tierService.getTierList(request);
    }

    @PostMapping("/update-range")
    public ApiResponse<UpdateTierRangeResponse> updateRange(@RequestBody UpdateTierRangeRequest request) {
        return tierService.updateTierRange(request);
    }
}
