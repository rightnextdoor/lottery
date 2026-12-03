package com.lotteryapp.lottery.dto.rules.response;

import java.util.List;

public record RulesReadinessResponse(boolean generationReady, boolean checkingReady,
        List<String> generationIssues, List<String> checkingIssues, List<String> warnings) {}
