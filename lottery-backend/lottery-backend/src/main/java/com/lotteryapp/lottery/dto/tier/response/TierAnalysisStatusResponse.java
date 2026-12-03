package com.lotteryapp.lottery.dto.tier.response;

import com.lotteryapp.lottery.domain.numbers.tier.TierAnalysis;
import java.time.LocalDate;
import java.util.Map;

public record TierAnalysisStatusResponse(String analysisId, Long gameModeId, long formatVersion,
        long settingsRevision, int calculationVersion, String drawSlot, LocalDate startDate, LocalDate endDate,
        LocalDate targetEndDate, LocalDate processedThrough, long processedDraws, long rangeDraws,
        TierAnalysis.Status status, boolean ready, int hotPercent, int midPercent, int coldPercent,
        String message, Map<String, Object> history, long generation, LocalDate dirtyFrom, long inputRevision) {}
