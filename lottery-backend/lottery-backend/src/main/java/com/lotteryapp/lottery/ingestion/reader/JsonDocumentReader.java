package com.lotteryapp.lottery.ingestion.reader;

import com.lotteryapp.lottery.domain.source.SourceType;
import java.util.List;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
public class JsonDocumentReader implements DocumentReader {
    private final JsonMapper mapper = JsonMapper.builder().build();
    public SourceType type() { return SourceType.JSON; }
    public SourceDocument read(byte[] bytes) {
        var root = mapper.readTree(bytes);
        if (root == null || !root.isObject() && !root.isArray()) throw new IllegalArgumentException("JSON must contain an object or array");
        return new SourceDocument(type(), "", null, root, List.of(), false);
    }
}
