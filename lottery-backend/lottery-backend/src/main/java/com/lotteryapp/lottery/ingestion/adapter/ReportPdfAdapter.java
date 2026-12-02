package com.lotteryapp.lottery.ingestion.adapter;

import com.lotteryapp.lottery.domain.source.*;
import com.lotteryapp.lottery.ingestion.model.IngestedDraw;
import com.lotteryapp.lottery.ingestion.reader.SourceDocument;
import java.util.List;
import java.time.LocalDate;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

@Component
public class ReportPdfAdapter implements SourceAdapter {
    private static final Pattern FL_POWERBALL = Pattern.compile("^\\s*(\\d{1,2})/(\\d{1,2})/(\\d{2}|\\d{4})\\s+"
            + "(\\d{1,2}\\s+\\d{1,2}\\s+\\d{1,2}\\s+\\d{1,2}\\s+\\d{1,2})\\s+PB\\s+(\\d{1,2})"
            + "(?:\\s+X(\\d+))?\\s+POWERBALL\\s*$");
    public boolean supports(Source source, SourceCapability capability) {
        if ("MEGA_FL_RESULTS_PDF".equals(source.getParserKey())) return false;
        return source.getSourceType() == SourceType.PDF && (capability.name().startsWith("DRAW_")
                || capability == SourceCapability.RULES || capability == SourceCapability.SCHEDULE);
    }
    public ExtractionResult extract(SourceDocument document, Source source, ExtractionRequest request) {
        ExtractionResult result = new ExtractionResult();
        result.setSourceExhausted(!document.truncated());
        if (request.capability() == SourceCapability.RULES) result.setRules(GameInformationExtractor.rules(document.text()));
        else if (request.capability() == SourceCapability.SCHEDULE) result.setSchedule(GameInformationExtractor.schedule(document.text()));
        else {
            for (String line : document.text().split("\\R")) {
                var florida = FL_POWERBALL.matcher(line);
                if ("POWERBALL_FL_RESULTS_PDF".equals(source.getParserKey()) && florida.matches()) {
                    try {
                    int year = Integer.parseInt(florida.group(3));
                    LocalDate date = LocalDate.of(year < 100 ? 2000 + year : year,
                            Integer.parseInt(florida.group(1)), Integer.parseInt(florida.group(2)));
                    if (request.contains(date)) result.getDraws().add(IngestedDraw.builder().drawDate(date)
                            .whiteNumbers(ExtractedValues.numbers(florida.group(4)))
                            .redNumbers(List.of(Integer.parseInt(florida.group(5))))
                            .multiplier(ExtractedValues.integer(florida.group(6))).build());
                    } catch (java.time.DateTimeException exception) { result.issue("Invalid date in Powerball PDF row: " + line); }
                    continue;
                }
                var dates = ExtractedValues.dates(line);
                if (dates.size() != 1 || !request.contains(dates.get(0).date())) continue;
                String tail = line.substring(dates.get(0).end()).trim();
                // Only numeric result columns in a dated row; exclude prose and monetary tables.
                if (!tail.matches("[\\d\\s,–—-]+")) continue;
                result.getDraws().add(IngestedDraw.builder().drawDate(dates.get(0).date())
                        .whiteNumbers(ExtractedValues.numbers(tail)).redNumbers(List.of()).build());
            }
        }
        return result;
    }
}
