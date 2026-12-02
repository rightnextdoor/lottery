package com.lotteryapp.lottery.ingestion.reader;

import com.lotteryapp.lottery.domain.source.SourceType;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class CsvDocumentReader implements DocumentReader {
    @Value("${lottery.ingestion.maxRows:100000}") private int maxRows;
    public SourceType type() { return SourceType.CSV; }
    public SourceDocument read(byte[] bytes) {
        String input = new String(bytes, StandardCharsets.UTF_8).replaceFirst("^\\uFEFF", "");
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i <= input.length(); i++) {
            char value = i == input.length() ? '\n' : input.charAt(i);
            if (value == '"') {
                if (quoted && i + 1 < input.length() && input.charAt(i + 1) == '"') { field.append('"'); i++; }
                else if (quoted || field.length() == 0) quoted = !quoted;
                else field.append(value);
            } else if (!quoted && (value == ',' || value == '\r' || value == '\n')) {
                row.add(field.toString().trim()); field.setLength(0);
                if (value != ',') {
                    if (row.stream().anyMatch(cell -> !cell.isBlank())) rows.add(List.copyOf(row));
                    row.clear();
                    if (value == '\r' && i + 1 < input.length() && input.charAt(i + 1) == '\n') i++;
                    if (rows.size() >= Math.max(1, maxRows)) return new SourceDocument(type(), "", null, null, rows, true);
                }
            } else field.append(value);
        }
        if (quoted) return new SourceDocument(type(), "", null, null, rows, true,
                List.of("CSV ends inside a quoted field; earlier complete rows were retained"));
        return new SourceDocument(type(), "", null, null, rows, false);
    }
}
