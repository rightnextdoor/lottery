package com.lotteryapp.lottery.ingestion.adapter;

import com.lotteryapp.common.exception.BadRequestException;
import com.lotteryapp.lottery.domain.source.*;
import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Component;

@Component
public class SourceAdapters {
    private final List<SourceAdapter> adapters;
    public SourceAdapters(List<SourceAdapter> adapters) { this.adapters = List.copyOf(adapters); }
    public SourceAdapter resolve(Source source, SourceCapability capability) {
        String key = source.getParserKey() == null ? "" : source.getParserKey().toUpperCase(Locale.ROOT);
        if (key.isBlank() || key.endsWith("_PENDING")) throw new BadRequestException("Endpoint adapter is not implemented: " + key);
        boolean recognized = key.matches("(?:HTML|CSV|JSON|PDF)(?:DRAW|RULES|SCHEDULE|GAMELIST)PARSER")
                || key.matches("(?:POWERBALL|MEGA)_[A-Z0-9_]+_(?:HTML|CSV|JSON|PDF)")
                || List.of("MULTI_OFFICIAL_HTML", "TEXAS_HTML", "TEXAS_OFFICIAL_GAME_LIST_HTML", "LOTTERYUSA_HTML", "LOTTERYPOST_HTML",
                        "STRUCTURED_JSON", "STRUCTURED_CSV", "REPORT_PDF", "REGIONAL_HTML").contains(key);
        if (!recognized) throw new BadRequestException("Unknown source adapter key: " + source.getParserKey());
        SourceType declared = key.contains("CSV") ? SourceType.CSV : key.contains("JSON") ? SourceType.JSON
                : key.contains("PDF") ? SourceType.PDF : SourceType.HTML;
        SourceType actual = source.getSourceType() == SourceType.API ? SourceType.JSON : source.getSourceType();
        if (declared != actual) throw new BadRequestException("Adapter key and document format disagree");
        List<SourceAdapter> matches = adapters.stream().filter(adapter -> adapter.supports(source, capability)).toList();
        if (matches.size() != 1) throw new BadRequestException("No unique adapter for format " + source.getSourceType()
                + ", capability " + capability + ", endpoint " + source.getEndpointKey());
        return matches.get(0);
    }
}
