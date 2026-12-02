package com.lotteryapp.lottery.ingestion.reader;

import com.lotteryapp.lottery.domain.source.SourceType;

public interface DocumentReader {
    SourceType type();
    SourceDocument read(byte[] bytes) throws Exception;
}
