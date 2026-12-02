package com.lotteryapp.lottery.service;

import com.lotteryapp.common.exception.BadRequestException;
import com.lotteryapp.lottery.domain.source.*;
import com.lotteryapp.lottery.ingestion.adapter.SourceAdapters;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class SourceConfigurationValidator {
    private final SourceAdapters adapters;

    public void validate(Source source) {
        boolean[] supported = {source.isSupportsGameList(), source.isDrawLatest(), source.isDrawByDate(),
                source.isDrawHistory(), source.isSupportsRules(), source.isSupportsSchedule(),
                source.isSupportsJackpotAmount(), source.isSupportsCashValue(), source.isSupportsDrawTime(), source.isSupportsDrawTimeZone()};
        SourceCapability[] capabilities = {SourceCapability.GAME_LIST, SourceCapability.DRAW_LATEST, SourceCapability.DRAW_BY_DATE,
                SourceCapability.DRAW_HISTORY, SourceCapability.RULES, SourceCapability.SCHEDULE,
                SourceCapability.JACKPOT_AMOUNT, SourceCapability.CASH_VALUE, SourceCapability.DRAW_TIME, SourceCapability.TIME_ZONE};
        boolean any = false;
        for (int i = 0; i < supported.length; i++) {
            if (!supported[i]) continue;
            any = true;
            if (source.isEnabled()) adapters.resolve(source, capabilities[i]);
        }
        if (!any) throw new BadRequestException("Configure at least one source capability");
    }
}
