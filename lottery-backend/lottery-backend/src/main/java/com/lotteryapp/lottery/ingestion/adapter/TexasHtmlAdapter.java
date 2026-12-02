package com.lotteryapp.lottery.ingestion.adapter;

import com.lotteryapp.lottery.domain.source.*;
import com.lotteryapp.lottery.ingestion.model.*;
import com.lotteryapp.lottery.ingestion.reader.*;
import java.time.LocalDate;
import java.util.*;
import org.springframework.stereotype.Component;

@Component
public class TexasHtmlAdapter implements SourceAdapter {
    public boolean supports(Source source, SourceCapability capability) {
        return source.getSourceType() == SourceType.HTML
                && ExtractedValues.host(source.getUrlTemplate()).equals("texaslottery.com");
    }
    public ExtractionResult extract(SourceDocument document, Source source, ExtractionRequest request) {
        ExtractionResult result = new ExtractionResult();
        if (request.capability() == SourceCapability.GAME_LIST) {
            Map<String, IngestedGameList.GameInfo> games = new LinkedHashMap<>();
            for (HtmlDocument.Node node : document.html().root().find(n -> n.tag.matches("h[1-6]"))) {
                String title = node.text();
                if (!title.startsWith("Latest Results for ")) continue;
                String name = title.substring("Latest Results for ".length()).replace("®", "").replace("™", "").trim();
                String key = name.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]+", "_");
                games.putIfAbsent(key, IngestedGameList.GameInfo.builder().gameKey(key).displayName(name).build());
            }
            if (!games.isEmpty()) {
                for (var game : games.values()) {
                    String folder = switch (game.getGameKey()) {
                        case "POWERBALL" -> "Powerball"; case "MEGA_MILLIONS" -> "Mega_Millions";
                        case "LOTTO_TEXAS" -> "Lotto_Texas"; case "TEXAS_TWO_STEP" -> "Texas_Two_Step";
                        case "CASH_FIVE" -> "Cash_Five"; case "ALL_OR_NOTHING" -> "All_or_Nothing";
                        case "PICK_3" -> "Pick_3"; case "DAILY_4" -> "Daily_4"; default -> null;
                    };
                    if (folder != null) game.setOfficialUrl("https://www.texaslottery.com/export/sites/lottery/Games/" + folder + "/index.html");
                }
                result.setCatalog(IngestedGameList.builder().stateCode(request.stateCode())
                        .authoritativeStateCatalog(!document.truncated() && document.text().contains("Latest Results for"))
                        .games(new ArrayList<>(games.values())).build());
            }
            return result;
        }
        if (request.capability() == SourceCapability.RULES) {
            IngestedRules reference = TexasRuleFormatExtractor.extract(document, source, request);
            result.setRules(TexasRuleFormatExtractor.isReference(source) ? reference : GameInformationExtractor.rules(document.text()));
        }
        else if (request.capability() == SourceCapability.SCHEDULE) result.setSchedule(GameInformationExtractor.schedule(document.text()));
        else if (!request.isDrawResult()) {
            String text = document.text();
            var headings = document.html().root().find(node -> node.tag.matches("h[1-6]")
                    && node.text().contains("Winning Numbers") && ExtractedValues.matchesGame(node.text(), request));
            int heading = headings.isEmpty() ? -1 : text.indexOf(headings.get(0).text());
            if (heading >= 0) GameInformationExtractor.metadata(text.substring(heading), result);
            else result.issue("Cannot identify the game's metadata section without mixing other game banners");
        }
        else {
            for (HtmlDocument.Node table : document.html().root().tags("table")) {
                List<String> headers = table.tags("th").stream().map(HtmlDocument.Node::text).toList();
                if (headers.stream().noneMatch(h -> h.toLowerCase(Locale.ROOT).contains("winning numbers"))) continue;
                for (HtmlDocument.Node row : table.tags("tr")) {
                    List<HtmlDocument.Node> cells = row.children.stream().filter(n -> n.tag.equals("td")).toList();
                    if (cells.size() < 2) continue;
                    LocalDate date = ExtractedValues.date(cells.get(0).text());
                    if (date == null || !request.contains(date)) continue;
                    for (int i = 1; i < cells.size(); i++) {
                        if (i >= headers.size() || !headers.get(i).toLowerCase(Locale.ROOT).contains("winning numbers")) continue;
                        List<Integer> numbers = balls(cells.get(i));
                        if (numbers.isEmpty()) numbers = numericCell(cells.get(i).text());
                        if (!numbers.isEmpty()) {
                            IngestedDraw draw = IngestedDraw.builder().drawDate(date)
                                    .drawSlot(ExtractedValues.slot(headers.get(i))).whiteNumbers(numbers).redNumbers(List.of()).build();
                            for (int field = 0; field < Math.min(headers.size(), cells.size()); field++) {
                                String header = ExtractedValues.normalize(headers.get(field));
                                if (header.equals("jackpot") || header.equals("jackpotamount"))
                                    draw.setJackpotAmount(ExtractedValues.money(cells.get(field).text()));
                                if (header.equals("cashvalue") || header.equals("cashoption"))
                                    draw.setCashValue(ExtractedValues.money(cells.get(field).text()));
                            }
                            result.getDraws().add(draw);
                        }
                    }
                }
            }
            for (HtmlDocument.Node list : document.html().root().find(n -> n.tag.equals("ol") && n.hasClass("winningNumberBalls"))) {
                List<Integer> values = list.tags("li").stream().map(n -> ExtractedValues.integer(n.text())).filter(Objects::nonNull).toList();
                if (values.isEmpty() || (request.rules() != null && values.size() < request.rules().whitePickCount())) continue;
                HtmlDocument.Node context = list.parent;
                while (context != null && context.parent != null && !context.text().contains("Winning Numbers for")) context = context.parent;
                if (context == null) continue;
                String text = context.text();
                int position = text.indexOf("Winning Numbers for");
                String drawContext = position < 0 ? "" : text.substring(position, Math.min(text.length(), position + 140));
                LocalDate date = ExtractedValues.date(drawContext);
                IngestedDraw draw = IngestedDraw.builder().drawDate(date).drawSlot(ExtractedValues.slot(drawContext))
                        .whiteNumbers(values).redNumbers(List.of()).build();
                if (date == null) result.getUnresolved().add(draw);
                else if (request.contains(date)) result.getDraws().add(draw);
            }
        }
        return result;
    }
    private List<Integer> balls(HtmlDocument.Node node) {
        List<HtmlDocument.Node> lists = node.find(n -> n.tag.equals("ol") && n.hasClass("winningNumberBalls"));
        if (lists.isEmpty()) return List.of();
        return lists.get(0).tags("li").stream().map(n -> ExtractedValues.integer(n.text())).filter(Objects::nonNull).toList();
    }
    private List<Integer> numericCell(String text) {
        return text.matches("[\\d\\s,–—-]+") ? ExtractedValues.numbers(text) : List.of();
    }
}
