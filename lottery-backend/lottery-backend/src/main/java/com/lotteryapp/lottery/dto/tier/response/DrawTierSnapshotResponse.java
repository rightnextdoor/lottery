package com.lotteryapp.lottery.dto.tier.response;

import java.time.LocalDate;
import java.util.List;

public record DrawTierSnapshotResponse(Long drawResultId, LocalDate drawDate, String drawSlot, long drawOrdinal,
        Long mainCombinationId, Long bonusCombinationId, List<WinningTierResponse> winningTiers) {}
