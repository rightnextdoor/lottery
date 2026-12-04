package com.lotteryapp.lottery.dto.common;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

public record IdRequest(@NotNull @Positive Long id) {}
