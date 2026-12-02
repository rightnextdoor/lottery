package com.lotteryapp.lottery.ingestion.reader;

import com.lotteryapp.lottery.domain.source.SourceType;
import java.util.List;
import tools.jackson.databind.JsonNode;

public record SourceDocument(SourceType type, String text, HtmlDocument html, JsonNode json,
        List<List<String>> rows, boolean truncated, List<String> issues) {
    public SourceDocument(SourceType type, String text, HtmlDocument html, JsonNode json,
            List<List<String>> rows, boolean truncated) {
        this(type, text, html, json, rows, truncated, List.of());
    }
}
