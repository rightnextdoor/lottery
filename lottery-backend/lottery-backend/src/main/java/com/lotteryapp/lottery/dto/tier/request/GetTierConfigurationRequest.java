package com.lotteryapp.lottery.dto.tier.request;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

public record GetTierConfigurationRequest(@NotNull @Positive Long gameModeId) {}
