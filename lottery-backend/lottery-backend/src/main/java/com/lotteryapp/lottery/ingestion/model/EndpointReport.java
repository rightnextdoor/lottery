package com.lotteryapp.lottery.ingestion.model;

import com.lotteryapp.lottery.domain.source.SourceCapability;
import com.lotteryapp.lottery.domain.source.SourceType;
import java.time.Instant;
import java.util.List;

public record EndpointReport(Long sourceId, String sourceKey, String endpointKey, String url,
        SourceType format, Integer priority, SourceCapability capability, Outcome outcome, String stage,
        int accepted, int unresolved, boolean sourceExhausted, List<String> issues, Instant fetchedAt) {
    public enum Outcome { COMPLETE, PARTIAL, NO_APPLICABLE_DATA, FAILED }
}
