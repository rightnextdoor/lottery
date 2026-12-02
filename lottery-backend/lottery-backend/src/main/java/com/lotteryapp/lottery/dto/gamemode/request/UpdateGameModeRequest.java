package com.lotteryapp.lottery.dto.gamemode.request;

import java.time.LocalTime;
import jakarta.validation.Valid;
import com.lotteryapp.lottery.dto.gamemode.DrawTimeSlotDto;
import java.util.List;

import com.lotteryapp.lottery.domain.gamemode.DrawDay;
import jakarta.validation.constraints.NotNull;
import lombok.*;

import java.util.Set;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class UpdateGameModeRequest {

    @NotNull
    private Long id;

    private String displayName;

    private Set<DrawDay> drawDays;
    private LocalTime drawTimeLocal;
    private String drawTimeZoneId;
    @Valid
    private List<DrawTimeSlotDto> drawTimeSlots;
    private Set<String> availableStateCodes;
    private com.lotteryapp.lottery.domain.gamemode.GameScope scope;
    private String jurisdictionCode;
    @Valid
    private List<com.lotteryapp.lottery.dto.gamemode.DrawSchedulePeriodDto> drawScheduleHistory;
}
