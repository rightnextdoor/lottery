package com.lotteryapp.lottery.ingestion.adapter;

import com.lotteryapp.lottery.ingestion.model.*;
import java.util.ArrayList;
import java.util.List;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class ExtractionResult {
    private final List<IngestedDraw> draws = new ArrayList<>();
    private final List<IngestedDraw> unresolved = new ArrayList<>();
    private final List<String> issues = new ArrayList<>();
    private IngestedRules rules;
    private IngestedSchedule schedule;
    private IngestedGameList catalog;
    private final java.util.Map<String, Object> metadata = new java.util.LinkedHashMap<>();
    private boolean sourceExhausted = true;

    public boolean hasData() {
        return !draws.isEmpty() || hasRules() || hasSchedule() || !metadata.isEmpty()
                || (catalog != null && catalog.getGames() != null && !catalog.getGames().isEmpty());
    }
    public boolean hasRules() {
        return rules != null && (rules.getFormatStartDate() != null || rules.getWhiteMin() != null
                || rules.getWhiteMax() != null || rules.getWhitePickCount() != null || rules.getWhiteOrdered() != null
                || rules.getWhiteAllowRepeats() != null || rules.getRedMin() != null || rules.getRedMax() != null
                || rules.getRedPickCount() != null || rules.getRedOrdered() != null || rules.getRedAllowRepeats() != null
                || rules.getSupportedPlayTypes() != null || rules.getWinningConditions() != null);
    }
    public boolean hasSchedule() {
        return schedule != null && (schedule.getDrawDays() != null && !schedule.getDrawDays().isEmpty()
                || schedule.getDrawTimeLocal() != null || schedule.getDrawTimeZoneId() != null
                || schedule.getDrawTimeSlots() != null && !schedule.getDrawTimeSlots().isEmpty());
    }
    public void issue(String message) {
        if (issues.size() < 50) issues.add(message);
    }
}
