package com.lotteryapp.lottery.dto.batch.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.List;

public record SaveBatchRequest(@NotNull @Positive Long gameModeId, Boolean keepForever,
        @NotEmpty @Size(max = 100) List<@NotNull @Valid SavedSpecResultRequest> specResults,
        Long formatVersion, String drawSlot, java.time.LocalDate assignedDrawDate) {}
