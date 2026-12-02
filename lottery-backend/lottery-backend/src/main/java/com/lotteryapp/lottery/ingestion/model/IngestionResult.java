package com.lotteryapp.lottery.ingestion.model;

import com.lotteryapp.lottery.ingestion.adapter.ExtractionRequest;
import java.util.List;
import java.util.Map;

public record IngestionResult(ExtractionRequest request, List<IngestedDraw> draws,
        List<IngestedDraw> unresolved, IngestedRules rules, IngestedSchedule schedule,
        IngestedGameList catalog, Map<String, Object> metadata, List<EndpointReport> reports, boolean complete) {
}
