package com.lotteryapp.lottery.dto.batch.request;

import jakarta.validation.constraints.*;
import java.util.List;

public record ConfirmBatchRetentionRequest(@NotBlank @Size(max = 36) String reviewId,
        @NotNull @Size(max = 500) List<@NotNull @Positive Long> keepBatchIds,
        @NotNull @Size(max = 500) List<@NotNull @Positive Long> deleteBatchIds) {}
