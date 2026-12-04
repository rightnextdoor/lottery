package com.lotteryapp.lottery.dto.batch.response;

import lombok.Builder;
import java.time.Instant;

@Builder
public record BatchRetentionUpdateResponse(String message, boolean keepForever, Instant expiresAt) {}
