package com.lotteryapp.lottery.dto.batch.request;

import com.lotteryapp.lottery.domain.batch.BatchStatus;
import jakarta.validation.constraints.*;

public record ListBatchesRequest(@Positive Long gameModeId, BatchStatus status,
        @Min(0) Integer page, @Min(1) @Max(100) Integer size, String sortBy, String direction) {
    public int resolvedPage() { return page == null ? 0 : page; }
    public int resolvedSize() { return size == null ? 20 : size; }
}
