package com.lotteryapp.lottery.dto.tier.response;

public record TierSettingsResponse(Long gameModeId, int hotPercent, int midPercent, int coldPercent,
                                   long revision, boolean changed) {}
