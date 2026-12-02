package com.lotteryapp.lottery.ingestion.adapter;

import com.lotteryapp.lottery.domain.gamemode.RulesDefinition;
import com.lotteryapp.lottery.domain.draw.DrawIdentity;
import com.lotteryapp.lottery.domain.source.SourceCapability;
import com.lotteryapp.lottery.dto.gamemode.DrawTimeSlotDto;
import java.time.LocalDate;
import java.util.List;

public record ExtractionRequest(Long gameModeId, String modeKey, String displayName, String stateCode,
        SourceCapability capability, LocalDate start, LocalDate end, RulesDefinition rules,
        List<DrawTimeSlotDto> slots, boolean multiState, String requestedSlot, List<DrawIdentity> expectedDraws,
        boolean includeOptionalDrawMetadata) {
    public ExtractionRequest {
        if (expectedDraws != null) expectedDraws = List.copyOf(expectedDraws);
    }
    public boolean isDrawResult() {
        return capability == SourceCapability.DRAW_LATEST || capability == SourceCapability.DRAW_BY_DATE
                || capability == SourceCapability.DRAW_HISTORY;
    }

    public boolean requiresPublicationEvidence() {
        return !includeOptionalDrawMetadata && (capability == SourceCapability.JACKPOT_AMOUNT || capability == SourceCapability.CASH_VALUE);
    }

    public boolean contains(LocalDate date) {
        return date != null && (start == null || !date.isBefore(start)) && (end == null || !date.isAfter(end));
    }
}
