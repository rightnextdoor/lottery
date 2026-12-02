package com.lotteryapp.lottery.dto.draw.response;

import com.lotteryapp.lottery.domain.history.HistoryImportStatus;
import java.time.*;
import java.util.Map;

public record HistoryImportResponse(Long gameModeId, long formatVersion, HistoryImportStatus status,
        LocalDate startDate, LocalDate endDate, long expectedDraws, long availableDraws, long missingDraws,
        long insertedDraws, int attempts, Instant retryAt, String reason, String message,
        Map<String, Object> details, boolean canRetry) {}

