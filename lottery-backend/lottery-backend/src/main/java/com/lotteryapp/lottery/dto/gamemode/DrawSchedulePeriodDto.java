package com.lotteryapp.lottery.dto.gamemode;

import com.lotteryapp.lottery.domain.gamemode.DrawDay;
import jakarta.validation.constraints.*;
import java.time.LocalDate;
import java.util.Set;

public record DrawSchedulePeriodDto(@NotBlank String slotKey, @NotNull LocalDate startDate,
        @NotNull LocalDate endDate, @NotNull Set<@NotNull DrawDay> drawDays, @NotBlank String sourceRef) {}

