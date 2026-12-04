package com.lotteryapp.lottery.dto.batch.response;

import java.util.List;

public record RetentionNotificationResponse(boolean notificationPending, List<String> reviewIds) {}
