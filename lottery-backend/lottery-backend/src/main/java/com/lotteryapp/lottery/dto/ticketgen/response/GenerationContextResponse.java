package com.lotteryapp.lottery.dto.ticketgen.response;

import java.time.LocalDate;

public record GenerationContextResponse(Long gameModeId, long formatVersion, String drawSlot,
        LocalDate startDate, LocalDate endDate, String analysisId, Long settingsRevision, Long inputRevision,
        boolean favorFrequentlyDrawnNumbers, boolean excludeLastDrawNumbers, long choicesRevision, com.lotteryapp.lottery.dto.rules.response.RulesReadinessResponse rulesReadiness) {}
