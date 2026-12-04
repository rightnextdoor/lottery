package com.lotteryapp.lottery.dto.batch.response;

import java.util.List;
import lombok.Builder;

@Builder
public record BulkBatchCheckResponse(List<BatchCheckResponse> batches) {}
