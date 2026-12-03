package com.lotteryapp.lottery.dto.batch.request;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.List;

@com.fasterxml.jackson.annotation.JsonIgnoreProperties({"specNumber", "warnings"})
public record SavedSpecResultRequest(Boolean excludeLastDrawNumbers,
        @Min(1) @Max(1000) Integer ticketCount,
        @NotEmpty @Size(max = 1000) List<@NotNull @Valid SavedTicketRequest> tickets,
        @Positive Long mainCombinationId, @Positive Long bonusCombinationId,
        Boolean favorFrequentlyDrawnNumbers) {
    @JsonAnySetter
    public void rejectUnknown(String name, Object value) {
        throw new IllegalArgumentException("Unsupported saved-spec field: " + name + ". Legacy group selections are retired.");
    }
}
