package com.lotteryapp.lottery.dto.batch.response;

public record BatchNotificationResponse(long observedRevision, long acknowledgedRevision, boolean notificationPending, long readyCount) {}
