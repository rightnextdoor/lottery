package com.lotteryapp.lottery.ingestion.adapter;

import com.lotteryapp.lottery.domain.source.*;
import com.lotteryapp.lottery.ingestion.model.*;
import com.lotteryapp.lottery.ingestion.reader.*;
import java.time.LocalDate;
import java.util.*;
import org.springframework.stereotype.Component;

@Component
public class NationalLotteryHtmlAdapter implements SourceAdapter {
    public boolean supports(Source source, SourceCapability capability) {
        if (source.getSourceType() != SourceType.HTML) return false;
        return Set.of("powerball.com", "megamillions.com").contains(ExtractedValues.host(source.getUrlTemplate()))
                && capability != SourceCapability.GAME_LIST;
    }
    public ExtractionResult extract(SourceDocument document, Source source, ExtractionRequest request) {
        ExtractionResult result = new ExtractionResult();
        if (request.capability() == SourceCapability.RULES) result.setRules(GameInformationExtractor.rules(document.text()));
        else if (request.capability() == SourceCapability.SCHEDULE) {
            String descriptions = document.html().root().find(n -> n.tag.equals("meta")
                    && (n.attr("name").equals("description") || n.attr("property").equals("og:description")))
                    .stream().map(n -> n.attr("content")).distinct().collect(java.util.stream.Collectors.joining(" "));
            result.setSchedule(GameInformationExtractor.schedule(descriptions + " " + document.text()));
            if (!result.hasSchedule()) result.issue("HTML downloaded, but no recognizable drawing schedule was found");
        }
        else if (request.capability() == SourceCapability.GAME_LIST) {
            // Catalog ownership/classification is completed in the discovery section.
            result.issue("Multi-state catalog extraction requires an explicit catalog adapter");
        } else if (!request.isDrawResult()) GameInformationExtractor.metadata(document.text(), result);
        else {
            List<HtmlDocument.Node> containers = document.html().root().find(n -> n.tag.equals("a")
                    && n.attr("href").contains("/draw-result?") && !n.find(this::isMainBall).isEmpty());
            if (containers.isEmpty()) containers = document.html().root().find(n -> n.hasClass("game-ball-group") || n.hasClass("js_getWinningNumbers"));
            if (containers.isEmpty()) result.issue("HTML downloaded, but expected winning-number containers were not found; the layout or returned page may differ");
            boolean recognizedNumbers = false;
            for (HtmlDocument.Node container : containers) {
                if (container.parent != null && container.parent.hasClass("game-ball-group")) continue;
                List<HtmlDocument.Node> white = container.find(this::isMainBall);
                List<HtmlDocument.Node> red = container.find(n -> (n.hasClass("powerball") && n.hasClass("form-control")) || n.hasClass("winNumMB"));
                List<Integer> main = white.stream().map(n -> ExtractedValues.integer(n.text())).filter(Objects::nonNull).toList();
                List<Integer> bonus = red.stream().map(n -> ExtractedValues.integer(n.text())).filter(Objects::nonNull).toList();
                if (main.isEmpty() && bonus.isEmpty()) continue;
                recognizedNumbers = true;
                LocalDate date = ExtractedValues.date(container.attr("href"));
                if (date == null) date = ExtractedValues.date(container.text());
                if (date == null && container.parent != null) {
                    List<HtmlDocument.Node> labels = container.parent.find(n -> n.tag.matches("h[1-6]") || n.hasClass("winningNumbersDate"));
                    for (HtmlDocument.Node label : labels) { date = ExtractedValues.date(label.text()); if (date != null) break; }
                }
                IngestedDraw draw = IngestedDraw.builder().drawDate(date).whiteNumbers(main).redNumbers(bonus).build();
                HtmlDocument.Node context = container;
                while (context.parent != null && !context.hasClass("card-body") && !context.tag.equals("a")) context = context.parent;
                if ((context.hasClass("card-body") || context.tag.equals("a"))
                        && date != null && date.equals(ExtractedValues.date(context.text()))) {
                    GameInformationExtractor.drawMetadata(context.text(), draw);
                }
                if (date == null) result.getUnresolved().add(draw);
                else if (request.contains(date)) result.getDraws().add(draw);
            }
            if (!containers.isEmpty() && !recognizedNumbers)
                result.issue("Result containers were found, but their winning-number fields could not be read");
            // Previous-results pages can be paginated even when the current page has usable results.
            result.setSourceExhausted(!document.text().contains("Load More"));
        }
        return result;
    }
    private boolean isMainBall(HtmlDocument.Node node) {
        return node.hasClass("white-balls") || node.attr("class").matches(".*\\bwinNum[1-5]\\b.*");
    }
}
