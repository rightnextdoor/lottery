package com.lotteryapp.lottery.dto.gamemode.response;

import com.lotteryapp.lottery.domain.draw.ConflictDecision;

public record GameFieldConflictResponse(String field, Object manual, Object official, ConflictDecision decision,
        long revision, boolean resolved, boolean promptEligible, String activeOrigin) {}
