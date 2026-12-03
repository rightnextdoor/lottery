package com.lotteryapp.lottery.dto.ticketgen.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.LocalDate;
import java.util.List;

public record GenerateBatchRequest(
        @NotNull @Positive Long gameModeId,
        @NotEmpty @Size(max = 100) List<@NotNull @Valid TicketSpecRequest> ticketSpecs,
        LocalDate startDate, LocalDate endDate, String drawSlot
) {}
