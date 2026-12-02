package com.lotteryapp.lottery.dto.draw.request;

import jakarta.validation.constraints.NotNull;
import java.time.LocalDate;

public record RecheckOfficialDataRequest(@NotNull Long gameModeId, @NotNull LocalDate startDate,
        @NotNull LocalDate endDate, String drawSlot, Boolean retry) {}
