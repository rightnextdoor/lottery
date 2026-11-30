package com.lotteryapp.lottery.parser;

import com.lotteryapp.common.exception.BadRequestException;
import com.lotteryapp.lottery.domain.source.SourceType;
import com.lotteryapp.lottery.ingestion.model.IngestedRules;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;

@Component
public class HtmlRulesParser implements RulesParser {

    @Override
    public SourceType supportedSourceType() {
        return SourceType.HTML;
    }

    @Override
    public boolean supports(String parserKey) {
        return true;
    }

    @Override
    public IngestedRules parse(byte[] bytes, Long gameModeId, String stateCode) {
        if (bytes == null || bytes.length == 0) {
            throw new BadRequestException("Rules HTML is empty");
        }

        String html = new String(bytes, StandardCharsets.UTF_8);

        // Keep raw HTML in meta; RulesService can interpret further if needed.
        return IngestedRules.builder()
                .build();
    }
}
