package com.lotteryapp.lottery.ingestion.adapter;

import com.lotteryapp.lottery.domain.source.*;
import com.lotteryapp.lottery.ingestion.model.*;
import com.lotteryapp.lottery.ingestion.reader.*;
import java.time.LocalDate;
import java.util.*;
import org.springframework.stereotype.Component;

@Component
public class RegionalLotteryHtmlAdapter implements SourceAdapter {
    private static final Set<String> HOSTS = Set.of("lotteryusa.com", "lotterypost.com", "myarkansaslottery.com",
            "arizonalottery.com", "calottery.com", "nclottery.com", "floridalottery.com", "flalottery.com");
    public boolean supports(Source source, SourceCapability capability) {
        if (source.getSourceType() != SourceType.HTML) return false;
        String host = ExtractedValues.host(source.getUrlTemplate());
        return HOSTS.contains(host) && (capability != SourceCapability.GAME_LIST || host.equals("lotteryusa.com"));
    }
    public ExtractionResult extract(SourceDocument document, Source source, ExtractionRequest request) {
        ExtractionResult result = new ExtractionResult();
        if (request.capability() == SourceCapability.RULES) result.setRules(GameInformationExtractor.rules(document.text()));
        else if (request.capability() == SourceCapability.SCHEDULE) result.setSchedule(GameInformationExtractor.schedule(document.text()));
        else if (request.capability() == SourceCapability.GAME_LIST) {
            Map<String, IngestedGameList.GameInfo> games = new LinkedHashMap<>();
            for (var node : document.html().root().find(n -> n.hasClass("c-game-result-card__title"))) {
                String name = node.text().replaceAll("(?i)\\s+(Morning|Day|Midday|Evening|Night)$", "").trim();
                if (name.isBlank()) continue;
                String key = name.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]+", "_");
                games.putIfAbsent(key, IngestedGameList.GameInfo.builder().gameKey(key).displayName(name).build());
            }
            if (!games.isEmpty()) result.setCatalog(IngestedGameList.builder().stateCode(request.stateCode())
                    .games(new ArrayList<>(games.values())).build());
        } else if (!request.isDrawResult()) {
            List<HtmlDocument.Node> cards = document.html().root().find(n -> n.hasClass("c-game-result-card")
                    && ExtractedValues.matchesGame(n.text(), request));
            if (!cards.isEmpty()) GameInformationExtractor.metadata(cards.get(0).text(), result);
            else if (!source.getUrlTemplate().endsWith("/texas/")) GameInformationExtractor.metadata(document.text(), result);
        }
        else {
            for (HtmlDocument.Node row : document.html().root().tags("tr")) {
                if (row.hasClass("c-game-result-card") && !ExtractedValues.matchesGame(row.text(), request)) continue;
                LocalDate date = ExtractedValues.date(row.text());
                if (date != null && !request.contains(date)) continue;
                List<HtmlDocument.Node> balls = row.find(n -> n.hasClass("c-ball"));
                List<Integer> main = new ArrayList<>(), bonus = new ArrayList<>();
                if (!balls.isEmpty()) {
                    for (HtmlDocument.Node ball : balls) {
                        Integer number = ExtractedValues.integer(ball.text());
                        if (number == null || ball.hasClass("c-ball--fire")) continue;
                        if (ball.attr("class").matches(".*(?:powerball|mega|bonus).*")) bonus.add(number); else main.add(number);
                    }
                } else {
                    List<HtmlDocument.Node> cells = row.children.stream().filter(n -> n.tag.equals("td")).toList();
                    if (cells.size() < 2 || ExtractedValues.date(cells.get(0).text()) == null) continue;
                    String winning = cells.get(1).text();
                    if (!winning.matches("[\\d\\s,–—-]+")) continue;
                    main.addAll(ExtractedValues.numbers(winning));
                }
                if (main.isEmpty() && bonus.isEmpty()) continue;
                IngestedDraw draw = IngestedDraw.builder().drawDate(date).drawSlot(ExtractedValues.slot(row.text()))
                        .whiteNumbers(main).redNumbers(bonus).build();
                if (!row.hasClass("c-game-result-card")) GameInformationExtractor.drawMetadata(row.text(), draw);
                if (date == null) result.getUnresolved().add(draw); else result.getDraws().add(draw);
            }
            result.setSourceExhausted(false); // A result table alone cannot establish full historical coverage.
        }
        return result;
    }
}
