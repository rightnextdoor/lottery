package com.lotteryapp.lottery.parser;

import com.lotteryapp.common.exception.BadRequestException;
import com.lotteryapp.lottery.domain.source.SourceType;
import com.lotteryapp.lottery.ingestion.model.IngestedSchedule;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

@Component
public class HtmlScheduleParser implements ScheduleParser {

    private static final List<String> DAYS = List.of(
            "MONDAY","TUESDAY","WEDNESDAY","THURSDAY","FRIDAY","SATURDAY","SUNDAY"
    );

    @Override
    public SourceType supportedSourceType() {
        return SourceType.HTML;
    }

    @Override
    public boolean supports(String parserKey) {
        return true;
    }

    @Override
    public IngestedSchedule parse(byte[] bytes, Long gameModeId, String stateCode) {
        if (bytes == null || bytes.length == 0) {
            throw new BadRequestException("Schedule HTML is empty");
        }

        String html = new String(bytes, StandardCharsets.UTF_8);
        String text = ParserTextSupport.stripHtml(html);
        String upper = text.toUpperCase(Locale.ROOT);

        // days (best-effort)
        Set<String> foundDays = new LinkedHashSet<>();
        for (String d : DAYS) {
            if (upper.contains(d)) foundDays.add(d);
        }

        LocalTime drawTime = ParserTextSupport.parseTimeFirst(text);
        String tz = ParserTextSupport.parseTimeZoneIdFirst(text);

        return IngestedSchedule.builder()
                .gameModeId(gameModeId)
                .stateCode(stateCode)
                .drawDays(new ArrayList<>(foundDays))
                .drawTimeLocal(drawTime)
                .drawTimeZoneId(tz)
                .build();
    }
}
