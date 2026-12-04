package com.lotteryapp.lottery.dto.batch.request;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.validation.constraints.*;
import java.util.List;

public record SavedSpecResultRequest(@NotNull @Positive Integer specNumber,
        @NotEmpty @Size(max = 1000) List<SavedTicketRequest> tickets) {
    @JsonAnySetter
    public void rejectUnknown(String name, Object value) {
        throw new IllegalArgumentException("Unsupported saved-spec field: " + name + ". Save accepts only specNumber and tickets.");
    }
}
