package com.lotteryapp.lottery.dto.batch.response;

import java.time.Instant;
import java.util.List;

public record SavedBatchResponse(
        Long id,
        Long gameModeId,
        String name,
        Instant createdAt,
        Boolean keepForever,
        Instant expiresAt,
        Boolean checked,
        String status,
        List<TicketResponse> tickets,
        String invalidReason,
        String drawSlot,
        String originalRulesJson,
        java.time.LocalDate assignedDrawDate,
        Instant assignedDrawAt,
        Instant lastActivityAt,
        String assignmentError,
        List<CheckFailureResponse> failures,
        boolean canRetry
) {}
