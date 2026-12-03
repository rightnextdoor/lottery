package com.lotteryapp.lottery.dto.batch.response;

import java.time.*;
import java.util.List;

public record EligibleBatchDrawsResponse(Long batchId, LocalDate assignedDrawDate, String assignedDrawSlot,
        boolean canPreviewAlternates, int page, boolean hasNext, List<DrawOption> draws) {
    public record DrawOption(LocalDate drawDate, String drawSlot, Instant drawAt, boolean assigned) {}
}
