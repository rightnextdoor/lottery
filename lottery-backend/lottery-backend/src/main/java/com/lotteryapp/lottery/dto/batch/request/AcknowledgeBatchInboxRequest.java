package com.lotteryapp.lottery.dto.batch.request;

import jakarta.validation.constraints.*;

public record AcknowledgeBatchInboxRequest(@NotNull @Min(0) Long throughRevision) {}
