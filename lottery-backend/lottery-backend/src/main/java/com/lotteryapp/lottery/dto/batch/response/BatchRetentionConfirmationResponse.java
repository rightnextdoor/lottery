package com.lotteryapp.lottery.dto.batch.response;

import lombok.Builder;
import java.util.List;

@Builder
public record BatchRetentionConfirmationResponse(String reviewId, String message,
        List<String> keptBatchNames, List<String> deletedBatchNames, List<RetentionErrorResponse> errors) {}
