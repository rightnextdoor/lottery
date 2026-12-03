package com.lotteryapp.lottery.dto.batch.response;

import org.springframework.data.domain.Page;

public record BatchInboxResponse(long observedRevision, boolean notificationPending, Page<SavedBatchResponse> batches) {}
