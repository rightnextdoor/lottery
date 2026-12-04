package com.lotteryapp.lottery.dto.batch.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.LocalDate;
import java.util.List;

public record SaveBatchRequest(@NotNull @Positive Long gameModeId, Boolean keepForever,
        @NotEmpty @Size(max = 100) List<@NotNull @Valid SavedSpecResultRequest> specResults,
        @NotNull @Min(0) Long formatVersion, String drawSlot, LocalDate assignedDrawDate) {}
