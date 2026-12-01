package com.lotteryapp.lottery.service;

import com.lotteryapp.common.exception.BadRequestException;
import com.lotteryapp.lottery.domain.source.Source;
import com.lotteryapp.lottery.parser.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class SourceConfigurationValidator {
    private static final java.util.Set<String> LEGACY_KEYS = java.util.Set.of(
            "POWERBALL_OFFICIAL_PREVIOUS_RESULTS_HTML",
            "POWERBALL_OFFICIAL_DRAW_RESULT_HTML",
            "POWERBALL_TX_CSV",
            "POWERBALL_NY_CSV",
            "POWERBALL_NY_SOCRATA_JSON",
            "POWERBALL_FL_RESULTS_PDF",
            "POWERBALL_OFFICIAL_HOME_HTML",
            "POWERBALL_OFFICIAL_PRIZE_CHART_HTML",
            "POWERBALL_NC_RULES_PDF",
            "POWERBALL_FL_RULES_PDF",
            "POWERBALL_NC_HOW_TO_PLAY_HTML",
            "MEGA_OFFICIAL_PREVIOUS_DRAWINGS_HTML",
            "MEGA_OFFICIAL_WINNING_NUMBERS_HTML",
            "MEGA_TX_CSV",
            "MEGA_NY_CSV",
            "MEGA_NY_SOCRATA_JSON",
            "MEGA_FL_RESULTS_PDF",
            "MEGA_OFFICIAL_FAQS_HTML",
            "MEGA_OFFICIAL_HOW_TO_PLAY_HTML",
            "MEGA_NC_RULES_PDF",
            "MEGA_FL_RULES_PDF",
            "MEGA_NC_HOW_TO_PLAY_HTML",
            "MEGA_FL_GAME_PAGE_HTML");

    private final DrawParserRegistry drawParsers;
    private final RulesParserRegistry rulesParsers;
    private final ScheduleParserRegistry scheduleParsers;
    private final GameListParserRegistry catalogParsers;

    public void validate(Source _source) {
        boolean draw = _source.isDrawLatest() || _source.isDrawByDate() || _source.isDrawHistory();
        boolean metadata = _source.isSupportsJackpotAmount() || _source.isSupportsCashValue()
                || _source.isSupportsDrawTime() || _source.isSupportsDrawTimeZone();
        if (!draw && !metadata && !_source.isSupportsGameList() && !_source.isSupportsRules()
                && !_source.isSupportsSchedule()) {
            throw new BadRequestException("Configure at least one source capability");
        }
        if (!_source.isEnabled()) return;
        String key = _source.getParserKey();
        // These seed labels never had implementations. Keep them disabled until adapters exist.
        if (key.equalsIgnoreCase("HtmlMetaParser") || key.equalsIgnoreCase("HtmlPrizeParser")
                || key.endsWith("_PENDING")) {
            throw new BadRequestException("No implemented adapter for " + key + "; keep this endpoint disabled");
        }
        if (draw || metadata) checkKey(key, drawParsers.resolve(_source.getSourceType(), key));
        if (_source.isSupportsRules()) checkKey(key, rulesParsers.resolve(_source.getSourceType(), key));
        if (_source.isSupportsSchedule()) checkKey(key, scheduleParsers.resolve(_source.getSourceType(), key));
        if (_source.isSupportsGameList()) checkKey(key, catalogParsers.resolve(_source.getSourceType(), key));
    }
    private void checkKey(String key, Object parser) {
        if (!key.equalsIgnoreCase(parser.getClass().getSimpleName()) && !LEGACY_KEYS.contains(key)
                && !(parser instanceof TexasGameListParser && "TEXAS_OFFICIAL_GAME_LIST_HTML".equalsIgnoreCase(key))) {
            throw new BadRequestException("Parser key " + key + " does not identify an implemented adapter for this capability");
        }
    }
}
