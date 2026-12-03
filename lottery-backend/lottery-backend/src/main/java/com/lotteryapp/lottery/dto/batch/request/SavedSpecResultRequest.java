package com.lotteryapp.lottery.dto.batch.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.List;

public record SavedSpecResultRequest(
        @Positive Long whiteGroupId, @Positive Long redGroupId, Boolean excludeLastDrawNumbers,
        @Min(1) @Max(1000) Integer ticketCount,
        @NotEmpty @Size(max = 1000) List<@NotNull @Valid SavedTicketRequest> tickets,
        @Positive Long mainCombinationId, @Positive Long bonusCombinationId
) {}
