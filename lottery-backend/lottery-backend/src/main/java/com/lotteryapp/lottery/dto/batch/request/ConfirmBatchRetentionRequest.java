package com.lotteryapp.lottery.dto.batch.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.List;

public record ConfirmBatchRetentionRequest(
        @NotEmpty @Size(max = 500) List<@NotNull @Valid RetentionBatchReference> reviewedBatches,
        @NotNull @Size(max = 500) List<@NotNull @Positive Long> keepBatchIds,
        @NotNull @AssertTrue Boolean confirmDeletion) {}
