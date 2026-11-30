package com.lotteryapp.lottery.ingestion.model;

import com.lotteryapp.lottery.dto.gamemode.DrawTimeSlotDto;

import lombok.*;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;

@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class IngestedSchedule {

    private Long gameModeId;
    private String stateCode;

    private Long sourceId;
    private Instant fetchedAt;
    private Map<String, Object> meta;

    private List<String> drawDays;

    private LocalDate nextDrawDate;

    private LocalTime drawTimeLocal;
    private String drawTimeZoneId;
    private List<DrawTimeSlotDto> drawTimeSlots;
}
