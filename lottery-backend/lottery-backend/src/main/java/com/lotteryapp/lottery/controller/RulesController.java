package com.lotteryapp.lottery.controller;

import com.lotteryapp.lottery.service.RuleChangeService;
import com.lotteryapp.lottery.dto.rules.response.RuleChangeResponse;
import java.util.List;

import com.lotteryapp.lottery.dto.common.ApiResponse;
import com.lotteryapp.lottery.dto.rules.request.CreateRulesRequest;
import com.lotteryapp.lottery.dto.rules.request.AcknowledgeRuleChangeRequest;
import com.lotteryapp.lottery.dto.rules.request.GetRulesDetailRequest;
import com.lotteryapp.lottery.dto.rules.request.UpdateRulesRequest;
import com.lotteryapp.lottery.dto.rules.response.RulesResponse;
import com.lotteryapp.lottery.service.RulesService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/rules")
public class RulesController {

    private final RulesService rulesService;
    private final RuleChangeService changeService;

    public RulesController(RulesService rulesService, RuleChangeService changeService) {
        this.rulesService = rulesService;
        this.changeService = changeService;
    }

    @PostMapping("/readiness")
    public ApiResponse<com.lotteryapp.lottery.dto.rules.response.RulesReadinessResponse> readiness(
            @Valid @RequestBody GetRulesDetailRequest request) {
        return rulesService.readiness(request.getGameModeId());
    }

    @PostMapping("/winning-conditions/update")
    public ApiResponse<RulesResponse> winningConditions(
            @Valid @RequestBody com.lotteryapp.lottery.dto.rules.request.UpdateWinningConditionsRequest request) {
        return rulesService.updateWinningConditions(request);
    }

    @PostMapping("/create")
    public ApiResponse<RulesResponse> create(@Valid @RequestBody CreateRulesRequest request) {
        return rulesService.create(request);
    }

    @PostMapping("/update")
    public ApiResponse<RulesResponse> update(@Valid @RequestBody UpdateRulesRequest request) {
        return rulesService.update(request);
    }

    @PostMapping("/detail")
    public ApiResponse<RulesResponse> detail(@Valid @RequestBody GetRulesDetailRequest request) {
        return rulesService.detail(request);
    }

    @PostMapping("/changes")
    public List<RuleChangeResponse> changes(@Valid @RequestBody GetRulesDetailRequest request) {
        return changeService.changes(request.getGameModeId());
    }

    @PostMapping("/changes/acknowledge")
    public ApiResponse<Void> acknowledge(@Valid @RequestBody AcknowledgeRuleChangeRequest request) {
        changeService.acknowledge(request.gameModeId(), request.changeId());
        return ApiResponse.ok("Rule-change notification acknowledged", null);
    }
}
