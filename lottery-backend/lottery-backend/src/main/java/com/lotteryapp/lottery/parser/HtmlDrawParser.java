package com.lotteryapp.lottery.parser;

import com.lotteryapp.common.exception.BadRequestException;
import com.lotteryapp.lottery.domain.source.SourceType;
import com.lotteryapp.lottery.ingestion.model.IngestedDraw;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class HtmlDrawParser implements DrawParser {

    private static final Pattern MULT = Pattern.compile(
            "\\b(multiplier|powerplay|power play|megaplier)\\b[^0-9]{0,30}(\\d{1,2})",
            Pattern.CASE_INSENSITIVE
    );

    private static final Pattern JACKPOT = Pattern.compile(
            "\\b(jackpot|estimated jackpot)\\b[^$0-9]{0,40}\\$?\\s*([0-9]{1,3}(?:,[0-9]{3})+|[0-9]+)",
            Pattern.CASE_INSENSITIVE
    );

    private static final Pattern CASH = Pattern.compile(
            "\\b(cash value|estimated cash value|cash)\\b[^$0-9]{0,40}\\$?\\s*([0-9]{1,3}(?:,[0-9]{3})+|[0-9]+)",
            Pattern.CASE_INSENSITIVE
    );

    @Override
    public SourceType supportedSourceType() {
        return SourceType.HTML;
    }

    @Override
    public boolean supports(String parserKey) {
        // generic
        return true;
    }

    @Override
    public List<IngestedDraw> parse(byte[] bytes, Long gameModeId, String stateCode) {
        if (bytes == null || bytes.length == 0) {
            throw new BadRequestException("HTML is empty");
        }

        String html = new String(bytes, StandardCharsets.UTF_8);
        String text = ParserTextSupport.stripHtml(html);

        // Find dates in the document (supports ISO, MDY, and Month-name formats like "January 16, 2026").
        List<ParserTextSupport.DateMatch> dates = ParserTextSupport.findAllDates(text);
        if (dates.isEmpty()) {
            throw new BadRequestException("HTML parsed but no draw date was recognized");
        }

        Integer mult = parseMultiplier(text);
        Long jackpot = parseMoneyByPattern(text, JACKPOT);
        Long cash = parseMoneyByPattern(text, CASH);
        LocalTime drawTime = ParserTextSupport.parseTimeFirst(text);
        String tz = ParserTextSupport.parseTimeZoneIdFirst(text);

        // Build draws by splitting the document into (date ... next date) windows.
        List<IngestedDraw> out = new ArrayList<>();
        for (int i = 0; i < dates.size(); i++) {
            ParserTextSupport.DateMatch dm = dates.get(i);
            int start = dm.endIndex();
            int end = (i + 1 < dates.size()) ? dates.get(i + 1).startIndex() : text.length();

            String window = text.substring(start, Math.min(end, text.length()));

            // Extract only plausible lottery numbers (1..99).
            List<Integer> nums = ParserTextSupport.extractInts1to99(window);
            if (nums.isEmpty()) {
                // Some sites show numbers *before* the date. Fall back to a small window before the date.
                int backStart = Math.max(0, dm.startIndex() - 200);
                String backWindow = text.substring(backStart, dm.startIndex());
                nums = ParserTextSupport.extractInts1to99(backWindow);
            }

            if (nums.isEmpty()) {
                continue;
            }

            Map<String, Object> meta = new LinkedHashMap<>();
            meta.put("numbersCount", nums.size());
            meta.put("numbersRaw", new ArrayList<>(nums));

            out.add(IngestedDraw.builder()
                    .drawDate(dm.date())
                    // IMPORTANT: do not assume (5 white + 1 red). State games vary widely.
                    .whiteNumbers(new ArrayList<>(nums))
                    .redNumbers(List.of())
                    .multiplier(mult)
                    .jackpotAmount(jackpot)
                    .cashValue(cash)
                    .drawTimeLocal(drawTime)
                    .drawTimeZoneId(tz)
                    .meta(meta)
                    .build());
        }

        if (out.isEmpty()) {
            throw new BadRequestException("HTML parsed but no draws were recognized");
        }

        return out;
    }

    private static Integer parseMultiplier(String s) {
        if (s == null) return null;
        Matcher m = MULT.matcher(s);
        if (m.find()) {
            try {
                return Integer.parseInt(m.group(2));
            } catch (Exception ignore) {
            }
        }
        return null;
    }

    private static Long parseMoneyByPattern(String s, Pattern p) {
        if (s == null) return null;
        Matcher m = p.matcher(s);
        if (!m.find()) return null;
        try {
            return Long.parseLong(m.group(2).replace(",", ""));
        } catch (Exception ignore) {
            return null;
        }
    }
}
