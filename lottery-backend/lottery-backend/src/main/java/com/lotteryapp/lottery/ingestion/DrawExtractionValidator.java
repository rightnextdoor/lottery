package com.lotteryapp.lottery.ingestion;

import com.lotteryapp.lottery.ingestion.adapter.ExtractionRequest;
import com.lotteryapp.lottery.ingestion.model.IngestedDraw;
import java.util.*;
import org.springframework.stereotype.Component;

@Component
public class DrawExtractionValidator {
    public String normalize(IngestedDraw draw, ExtractionRequest request) {
        if (draw.getDrawTimeZoneId() != null) {
            try { java.time.ZoneId.of(draw.getDrawTimeZoneId()); }
            catch (java.time.DateTimeException exception) {
                draw.setDrawTimeZoneId(null);
                if (draw.getMeta() != null) draw.getMeta().put("ignoredTimeZone", "Source timezone was invalid");
            }
        }
        if (draw.getJackpotAmount() != null && draw.getJackpotAmount() < 0) draw.setJackpotAmount(null);
        if (draw.getCashValue() != null && draw.getCashValue() < 0) draw.setCashValue(null);
        if (draw.getMultiplier() != null && draw.getMultiplier() < 1) draw.setMultiplier(null);
        if (draw.getWhiteNumbers() == null) draw.setWhiteNumbers(new ArrayList<>());
        if (draw.getRedNumbers() == null) draw.setRedNumbers(new ArrayList<>());
        if (request.rules() == null) return "No rules available to validate winning numbers";
        var rules = request.rules();
        int main = rules.whitePickCount(), bonus = rules.redPickCount();
        if (draw.getRedNumbers().isEmpty() && bonus > 0 && draw.getWhiteNumbers().size() == main + bonus) {
            List<Integer> values = draw.getWhiteNumbers();
            draw.setWhiteNumbers(new ArrayList<>(values.subList(0, main)));
            draw.setRedNumbers(new ArrayList<>(values.subList(main, values.size())));
        }
        String issue = pool(draw.getWhiteNumbers(), main, rules.whiteMin(), rules.whiteMax(), rules.whiteAllowRepeats());
        if (issue == null) issue = pool(draw.getRedNumbers(), bonus, rules.redMin(), rules.redMax(), rules.redAllowRepeats());
        if (issue != null) return issue;
        String slot = draw.getDrawSlot();
        if (slot == null || slot.isBlank()) {
            if (request.slots().size() == 1) slot = request.slots().get(0).slotKey();
            else if (draw.getDrawTimeLocal() != null) {
                var matches = request.slots().stream().filter(s -> draw.getDrawTimeLocal().equals(s.drawTimeLocal())).toList();
                if (matches.size() == 1) slot = matches.get(0).slotKey();
            }
        }
        if (slot == null) return "Draw time slot is unresolved";
        String selected = slot.toUpperCase(Locale.ROOT);
        var matches = request.slots().stream().filter(s -> s.slotKey().equals(selected)).toList();
        if (matches.size() != 1) return "Source time slot is not configured for this game: " + selected;
        draw.setDrawSlot(selected);
        if (draw.getDrawTimeLocal() == null) draw.setDrawTimeLocal(matches.get(0).drawTimeLocal());
        if (draw.getDrawTimeZoneId() == null) draw.setDrawTimeZoneId(matches.get(0).drawTimeZoneId());
        if (draw.getDrawDate() == null) return "Draw date is unresolved";
        return null;
    }
    public boolean complete(IngestedDraw draw, ExtractionRequest request) {
        return request.rules() != null && draw.getDrawDate() != null && draw.getDrawSlot() != null
                && draw.getWhiteNumbers().size() == request.rules().whitePickCount()
                && draw.getRedNumbers().size() == request.rules().redPickCount();
    }
    private String pool(List<Integer> values, int expected, Integer min, Integer max, Boolean repeats) {
        if (values.size() > expected) return "Winning number count exceeds the configured pool size: " + values.size() + " > " + expected;
        if (values.isEmpty()) return null;
        if (min == null || max == null) return "Pool range is not configured";
        for (Integer value : values) if (value == null || value < min || value > max)
            return "Winning number " + value + " is outside pool range " + min + "-" + max;
        if (!Boolean.TRUE.equals(repeats) && new HashSet<>(values).size() != values.size()) return "Repeated numbers are not allowed in this pool: " + values;
        return null;
    }
}
