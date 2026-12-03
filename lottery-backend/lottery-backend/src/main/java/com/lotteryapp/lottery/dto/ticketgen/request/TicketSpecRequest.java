package com.lotteryapp.lottery.dto.ticketgen.request;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.lotteryapp.lottery.domain.gamemode.PlayType;
import jakarta.validation.constraints.*;
import java.util.Map;

public record TicketSpecRequest(@Min(1) @Max(1000) Integer ticketCount,
        @Positive Long mainCombinationId, @Positive Long bonusCombinationId,
        Map<PlayType, Integer> playTypeCounts) {
    public int resolvedTicketCount() { return ticketCount == null ? 1 : ticketCount; }

    @JsonAnySetter
    public void rejectUnknown(String name, Object value) {
        throw new IllegalArgumentException("Unsupported ticket-spec field: " + name + ". Use combination IDs and request-level generation options.");
    }
}
