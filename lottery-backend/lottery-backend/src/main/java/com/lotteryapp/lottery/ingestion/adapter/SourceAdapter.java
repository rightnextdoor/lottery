package com.lotteryapp.lottery.ingestion.adapter;

import com.lotteryapp.lottery.domain.source.Source;
import com.lotteryapp.lottery.domain.source.SourceCapability;
import com.lotteryapp.lottery.ingestion.reader.SourceDocument;

public interface SourceAdapter {
    boolean supports(Source source, SourceCapability capability);
    default String prepareUrl(String resolvedUrl, ExtractionRequest request) { return resolvedUrl; }
    ExtractionResult extract(SourceDocument document, Source source, ExtractionRequest request);
}
