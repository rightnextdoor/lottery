package com.lotteryapp.lottery.parser;

import com.lotteryapp.common.exception.BadRequestException;
import com.lotteryapp.lottery.domain.source.SourceType;
import com.lotteryapp.lottery.ingestion.model.IngestedDraw;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class PdfDrawParser implements DrawParser {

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
        return SourceType.PDF;
    }

    @Override
    public boolean supports(String parserKey) {
        return true;
    }

    @Override
    public List<IngestedDraw> parse(byte[] bytes, Long gameModeId, String stateCode) {
        if (bytes == null || bytes.length == 0) {
            throw new BadRequestException("PDF is empty");
        }

        String text;
        try (PDDocument doc = PDDocument.load(new ByteArrayInputStream(bytes))) {
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            text = stripper.getText(doc);
        } catch (Exception e) {
            throw new BadRequestException("Failed to read PDF: " + e.getMessage());
        }

        String normalized = text == null ? "" : text.replace('\u00A0', ' ').replaceAll("\\s{2,}", " ").trim();

        var dates = ParserTextSupport.findAllDates(normalized);
        if (dates.isEmpty()) {
            throw new BadRequestException("PDF parsed but no draw date was recognized");
        }

        Integer mult = parseMultiplier(normalized);
        Long jackpot = parseMoneyByPattern(normalized, JACKPOT);
        Long cash = parseMoneyByPattern(normalized, CASH);
        LocalTime drawTime = ParserTextSupport.parseTimeFirst(normalized);
        String tz = ParserTextSupport.parseTimeZoneIdFirst(normalized);

        List<IngestedDraw> out = new ArrayList<>();

        for (int i = 0; i < dates.size(); i++) {
            var dm = dates.get(i);
            int start = dm.endIndex();
            int end = (i + 1 < dates.size()) ? dates.get(i + 1).startIndex() : normalized.length();

            String window = normalized.substring(start, Math.min(end, normalized.length()));
            List<Integer> nums = ParserTextSupport.extractInts1to99(window);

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
            throw new BadRequestException("PDF parsed but draw numbers were not found");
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
