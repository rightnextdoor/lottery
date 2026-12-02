package com.lotteryapp.lottery.dto.gamemode.request;

import jakarta.validation.constraints.*;
import java.time.LocalDate;

public record GameFieldConflictRequest(@NotNull Long gameModeId, @NotBlank String field, Resolution resolution,
        Long expectedRevision, Boolean confirmHistoryDeletion, String confirmationToken, LocalDate effectiveDate) {
    public enum Resolution { MANUAL, OFFICIAL, DISMISS }
}
