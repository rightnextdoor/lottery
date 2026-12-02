package com.lotteryapp.lottery.ingestion.reader;

import com.lotteryapp.lottery.domain.source.SourceType;
import java.util.EnumMap;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
public class DocumentReaders {
    private final EnumMap<SourceType, DocumentReader> readers = new EnumMap<>(SourceType.class);
    public DocumentReaders(List<DocumentReader> items) {
        for (DocumentReader reader : items) {
            if (readers.put(reader.type(), reader) != null) throw new IllegalStateException("Duplicate document reader");
        }
    }
    public SourceDocument read(SourceType type, byte[] bytes) throws Exception {
        if (bytes == null || bytes.length == 0) throw new IllegalArgumentException("Response body is empty");
        DocumentReader reader = readers.get(type == SourceType.API ? SourceType.JSON : type);
        if (reader == null) throw new IllegalArgumentException("Unsupported document format: " + type);
        return reader.read(bytes);
    }
}
