package com.lotteryapp.lottery.ingestion.reader;

import com.lotteryapp.lottery.domain.source.SourceType;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
public class HtmlDocumentReader implements DocumentReader {
    public SourceType type() { return SourceType.HTML; }
    public SourceDocument read(byte[] bytes) throws Exception {
        HtmlDocument html = HtmlDocument.read(new String(bytes, StandardCharsets.UTF_8));
        String text = html.root().text();
        List<String> issues = text.isBlank() ? List.of("HTML reader produced no visible text from the downloaded page") : List.of();
        return new SourceDocument(type(), text, html, null, List.of(), html.truncated(), issues);
    }
}
