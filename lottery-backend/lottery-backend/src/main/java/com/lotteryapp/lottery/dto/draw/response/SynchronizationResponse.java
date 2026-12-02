package com.lotteryapp.lottery.dto.draw.response;

import com.lotteryapp.lottery.domain.history.SynchronizationJob.*;
import com.lotteryapp.lottery.domain.source.SourceCapability;
import java.time.*;
import java.util.Map;

public record SynchronizationResponse(String jobId, Long gameModeId, long formatVersion, Kind kind,
        Status status, SourceCapability capability, LocalDate requestedStartDate, LocalDate requestedEndDate,
        LocalDate startDate, LocalDate endDate, String drawSlot, Instant drawAt, Instant deadline,
        Instant nextAttemptAt, Instant lastAttemptAt, int attempts, long added, long corrected,
        long unchanged, long conflicted, long failed, long unresolved, String message,
        Map<String, Object> details, boolean canRetry) {}
