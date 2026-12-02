package com.lotteryapp.lottery.service;

import com.lotteryapp.common.exception.IngestionFailureException;
import com.lotteryapp.lottery.domain.gamemode.GameMode;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;
import java.util.*;

final class GameInformationCheckState {
    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private GameInformationCheckState() {}

    static Map<String, Object> failure(RuntimeException error) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("message", GameCatalogService.shortError(error));
        result.put("exceptionType", error.getClass().getSimpleName());
        if (error instanceof IngestionFailureException ingestion) {
            result.put("reason", ingestion.getReason());
            result.put("errorCode", ingestion.getErrorCode());
            result.put("ingestion", ingestion.getDetails());
        }
        return result;
    }

    static Map<String, Object> details(GameMode mode) {
        if (mode.getInformationCheckDetailsJson() == null) return new LinkedHashMap<>();
        return MAPPER.readValue(mode.getInformationCheckDetailsJson(), new TypeReference<Map<String, Object>>() {});
    }

    static void store(GameMode mode, Map<String, Object> details) {
        mode.setInformationCheckDetailsJson(details.isEmpty() ? null : MAPPER.writeValueAsString(details));
    }

    static void updateSetupStatus(GameMode mode) {
        boolean rulesAvailable = mode.getRules() != null && mode.getRules().getFormatStartDate() != null;
        boolean scheduleAvailable = !mode.getDrawDays().isEmpty()
                || mode.getDrawTimeSlots().stream().anyMatch(slot -> !slot.getDrawDays().isEmpty());
        mode.setSetupStatus(rulesAvailable && scheduleAvailable ? "READY_FOR_HISTORY" : "SETUP_INCOMPLETE");
    }

    static void scheduleSucceeded(GameMode mode) {
        capabilitySucceeded(mode, "SCHEDULE", "Schedule: ");
    }

    static void rulesSucceeded(GameMode mode) {
        capabilitySucceeded(mode, "RULES", "Rules: ");
        if (mode.getRules() != null && mode.getRules().getFormatStartDate() != null
                && "Active rule format start date is unavailable".equals(mode.getInformationCheckError()))
            mode.setInformationCheckError(null);
    }

    private static void capabilitySucceeded(GameMode mode, String capability, String legacyPrefix) {
        updateSetupStatus(mode);
        Map<String, Object> details = details(mode);
        boolean removed = details.remove(capability) != null;
        if ("READY_FOR_HISTORY".equals(mode.getSetupStatus()) && details.remove("SETUP") != null) removed = true;
        if (removed) {
            store(mode, details);
            String remaining = details.entrySet().stream().map(entry -> {
                if (entry.getValue() instanceof Map<?, ?> failure)
                    return entry.getKey() + ": " + Objects.toString(failure.get("message"), "Refresh needs attention");
                return entry.getKey() + ": Refresh needs attention";
            }).collect(java.util.stream.Collectors.joining("; "));
            mode.setInformationCheckError(remaining.isEmpty() ? null : remaining.substring(0, Math.min(1900, remaining.length())));
        } else if (mode.getInformationCheckDetailsJson() == null && mode.getInformationCheckError() != null
                && mode.getInformationCheckError().startsWith(legacyPrefix) && !mode.getInformationCheckError().contains(";")) {
            mode.setInformationCheckError(null);
        }
        if (mode.getInformationCheckError() == null) mode.setInformationRetryAfter(null);
    }
}
