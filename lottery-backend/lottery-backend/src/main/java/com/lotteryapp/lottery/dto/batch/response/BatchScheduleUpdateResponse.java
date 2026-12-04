package com.lotteryapp.lottery.dto.batch.response;

import lombok.Builder;
import java.time.Instant;
import java.time.LocalDate;

@Builder
public record BatchScheduleUpdateResponse(String message, LocalDate assignedDrawDate,
        Instant assignedDrawAt, String drawSlot) {}
