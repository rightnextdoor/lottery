package com.lotteryapp.lottery.dto.gamemode;

import com.lotteryapp.lottery.domain.gamemode.DrawDay;
import jakarta.validation.constraints.*;
import java.time.LocalTime;
import java.util.Set;

public record DrawTimeSlotDto(
        @NotBlank @Pattern(regexp = "[A-Za-z0-9_]{1,40}") String slotKey,
        @NotBlank @Size(max = 80) String label,
        @NotEmpty Set<@NotNull DrawDay> drawDays,
        @NotNull LocalTime drawTimeLocal,
        @NotBlank @Size(max = 60) String drawTimeZoneId
) {}
