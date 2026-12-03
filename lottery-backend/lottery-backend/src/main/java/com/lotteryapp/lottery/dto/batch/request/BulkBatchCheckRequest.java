package com.lotteryapp.lottery.dto.batch.request;

import jakarta.validation.constraints.*;
import java.util.List;

public record BulkBatchCheckRequest(@NotEmpty @Size(max = 100) List<@NotNull @Positive Long> batchIds, Boolean retry) {}
