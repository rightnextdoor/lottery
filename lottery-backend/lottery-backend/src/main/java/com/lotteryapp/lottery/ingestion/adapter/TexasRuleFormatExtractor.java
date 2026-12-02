package com.lotteryapp.lottery.ingestion.adapter;

import com.lotteryapp.lottery.domain.source.Source;
import com.lotteryapp.lottery.ingestion.model.IngestedRules;
import com.lotteryapp.lottery.ingestion.reader.SourceDocument;
import java.time.*;
import java.util.*;
import java.util.regex.*;

final class TexasRuleFormatExtractor {
    private TexasRuleFormatExtractor() {}

    static boolean isReference(Source source) {
        String path = java.net.URI.create(source.getUrlTemplate()).getPath();
        return path.equals("/export/sites/lottery/Games/Lotto_Texas/Winning_Numbers/download.html")
                || path.equals("/export/sites/lottery/About_Us/Milestones/index.html");
    }

    static IngestedRules extract(SourceDocument document, Source source, ExtractionRequest request) {
        if (!"TX".equalsIgnoreCase(request.stateCode())) return null;
        String path = java.net.URI.create(source.getUrlTemplate()).getPath();
        String game = ExtractedValues.normalize(request.modeKey());
        LocalDate date = null;
        String basis = null;
        if (game.endsWith("lottotexas") && path.equals("/export/sites/lottery/Games/Lotto_Texas/Winning_Numbers/download.html")
                && compatible(request, 6, 54)) {
            // The active CSV layout is explicitly bounded by a date and six main-number columns.
            Matcher current = Pattern.compile("(?i)([A-Za-z]+\\s+\\d{1,2},?\\s+\\d{4})\\s+to\\s+present\\s*:\\s*"
                    + "Game Name,?\\s*Month,?\\s*Day,?\\s*Year,?\\s*Num1,?\\s*Num2,?\\s*Num3,?\\s*Num4,?\\s*Num5,?\\s*Num6")
                    .matcher(document.text());
            if (current.find()) { date = ExtractedValues.date(current.group(1)); basis = "FIRST_DRAW_CURRENT_SIX_NUMBER_FORMAT"; }
        } else if (game.endsWith("cashfive") && path.equals("/export/sites/lottery/About_Us/Milestones/index.html")
                && compatible(request, 5, 35)) {
            for (var row : document.html().root().tags("tr")) {
                var cells = row.children.stream().filter(node -> node.tag.equals("td")).toList();
                if (cells.size() < 2) continue;
                String event = cells.get(1).text();
                if (!Pattern.compile("(?i)\\bCash Five\\s+relaunches\\s+with\\s+a\\s+new\\s+matrix\\b").matcher(event).find()) continue;
                LocalDate candidate = ExtractedValues.date(cells.get(0).text());
                if (candidate != null && !candidate.isAfter(LocalDate.now(ZoneId.of("America/Chicago")))
                        && (date == null || candidate.isAfter(date))) date = candidate;
            }
            basis = "OFFICIAL_MATRIX_RELAUNCH_DATE";
        }
        if (date == null) return null;
        Map<String, Object> evidence = new LinkedHashMap<>();
        evidence.put("sourceUrl", source.getUrlTemplate()); evidence.put("basis", basis);
        evidence.put("formatStartDate", date.toString());
        return IngestedRules.builder().formatStartDate(date)
                .meta(Map.of("formatStartDateEvidence", evidence)).build();
    }

    private static boolean compatible(ExtractionRequest request, int count, int max) {
        var rules = request.rules();
        return rules == null || Objects.equals(rules.whitePickCount(), count) && Objects.equals(rules.whiteMin(), 1)
                && Objects.equals(rules.whiteMax(), max) && Objects.equals(rules.redPickCount(), 0)
                && !Boolean.TRUE.equals(rules.whiteOrdered()) && !Boolean.TRUE.equals(rules.whiteAllowRepeats());
    }
}
