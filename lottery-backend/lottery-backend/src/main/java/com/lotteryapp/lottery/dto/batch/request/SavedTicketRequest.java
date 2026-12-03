package com.lotteryapp.lottery.dto.batch.request;

import com.lotteryapp.lottery.domain.gamemode.PlayType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

public record SavedTicketRequest(@NotNull @Min(1) Integer ticketNumber,
        @NotNull @Valid SavedPicksRequest picks, PlayType playType) {}
