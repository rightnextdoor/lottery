package com.lotteryapp.lottery.dto.ticketgen.request;

import com.lotteryapp.lottery.domain.gamemode.PlayType;
import jakarta.validation.constraints.*;
import java.util.Map;

public record TicketSpecRequest(
        @Min(1) @Max(1000) Integer ticketCount,
        @Positive Long whiteGroupId,
        @Positive Long redGroupId,
        Boolean excludeLastDrawNumbers,
        @Positive Long mainCombinationId,
        @Positive Long bonusCombinationId,
        Map<PlayType, Integer> playTypeCounts
) {
    public int resolvedTicketCount() { return ticketCount == null ? 1 : ticketCount; }
}
