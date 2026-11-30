package com.lotteryapp.lottery.parser;

import com.lotteryapp.common.exception.BadRequestException;
import com.lotteryapp.lottery.domain.source.SourceType;
import com.lotteryapp.lottery.ingestion.model.IngestedGameList;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

@Component
public class TexasGameListParser implements GameListParser {
    private static final Pattern RESULT_HEADING = Pattern.compile(
            "(?is)<h([1-6])\\b[^>]*>\\s*Latest\\s+Results\\s+for\\s+(.+?)</h\\1\\s*>");

    @Override
    public SourceType supportedSourceType() {
        return SourceType.HTML;
    }

    @Override
    public boolean supports(String _parserKey) {
        return "TEXAS_OFFICIAL_GAME_LIST_HTML".equalsIgnoreCase(_parserKey);
    }

    @Override
    public IngestedGameList parse(byte[] _bytes, String _stateCode) {
        if (!"TX".equalsIgnoreCase(_stateCode)) {
            throw new BadRequestException("Texas catalog parser requires stateCode TX");
        }
        if (_bytes == null || _bytes.length == 0) {
            throw new BadRequestException("Texas game catalog HTML is empty");
        }
        Matcher headings = RESULT_HEADING.matcher(new String(_bytes, StandardCharsets.UTF_8));
        Map<String, IngestedGameList.GameInfo> games = new LinkedHashMap<>();
        while (headings.find()) {
            String name = ParserTextSupport.stripHtml(headings.group(2))
                    .replace("&reg;", "").replace("&trade;", "")
                    .replace("®", "").replace("™", "").trim();
            if (name.isBlank()) continue;
            String key = name.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]+", "_");
            games.putIfAbsent(key, IngestedGameList.GameInfo.builder()
                    .gameKey(key).displayName(name).build());
        }
        if (games.isEmpty()) {
            throw new BadRequestException("Texas catalog contains no recognized draw-game result headings");
        }
        return IngestedGameList.builder().stateCode("TX")
                .games(new ArrayList<>(games.values())).build();
    }
}
