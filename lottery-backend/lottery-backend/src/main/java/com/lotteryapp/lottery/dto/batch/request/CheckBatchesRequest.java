package com.lotteryapp.lottery.dto.batch.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.List;

public record CheckBatchesRequest(@NotEmpty @Size(max = 100) List<@NotNull @Valid BatchCheckRequest> batches) {}
