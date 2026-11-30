package com.lotteryapp.lottery.dto.draw.request;

import jakarta.validation.constraints.*;

public record AssignDrawTimeSlotRequest(@NotNull Long drawResultId, @NotBlank String drawSlot) {}
