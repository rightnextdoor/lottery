package com.lotteryapp.lottery.dto.ticketgen.request;

import jakarta.validation.constraints.*;

public record GetGenerationChoicesRequest(@NotNull @Positive Long gameModeId) {}
