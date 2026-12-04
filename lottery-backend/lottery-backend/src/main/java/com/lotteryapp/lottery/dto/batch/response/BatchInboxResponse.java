package com.lotteryapp.lottery.dto.batch.response;

import com.lotteryapp.lottery.dto.common.ListResponse;
import lombok.Builder;

@Builder
public record BatchInboxResponse(boolean notificationPending,
        ListResponse<BatchListItemResponse> batches) {}
