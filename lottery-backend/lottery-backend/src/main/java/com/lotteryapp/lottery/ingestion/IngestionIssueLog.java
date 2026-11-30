package com.lotteryapp.lottery.ingestion;

import com.lotteryapp.lottery.ingestion.model.IngestionCapability;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;

public final class IngestionIssueLog {

    public enum AttemptStatus {
        SUCCESS,
        HTTP_ERROR,
        EMPTY_RESPONSE,
        PARSE_ERROR,
        VALIDATION_ERROR,
        CONFIG_ERROR,
        UNKNOWN_ERROR
    }

    public record Attempt(
            Instant timestamp,
            String stateCode,
            String modeKey,
            IngestionCapability capability,
            int priority,
            String sourceType,
            String parserKey,
            String resolvedUrl,
            AttemptStatus status,
            String message,
            String exceptionClass,
            String stackTop
    ) {}

    private final String runId;
    private final List<Attempt> attempts = new CopyOnWriteArrayList<>();

    public IngestionIssueLog(String runId) {
        this.runId = Objects.requireNonNull(runId);
    }

    public String getRunId() {
        return runId;
    }

    public List<Attempt> getAttempts() {
        return List.copyOf(attempts);
    }

    public void recordSuccess(String stateCode,
                              String modeKey,
                              IngestionCapability capability,
                              int priority,
                              String sourceType,
                              String parserKey,
                              String resolvedUrl) {
        attempts.add(new Attempt(
                Instant.now(), stateCode, modeKey, capability, priority,
                sourceType, parserKey, resolvedUrl,
                AttemptStatus.SUCCESS, null, null, null
        ));
    }

    public void recordFailure(String stateCode,
                              String modeKey,
                              IngestionCapability capability,
                              int priority,
                              String sourceType,
                              String parserKey,
                              String resolvedUrl,
                              AttemptStatus status,
                              String message,
                              Throwable ex) {
        String exClass = (ex == null) ? null : ex.getClass().getName();
        String stackTop = null;
        if (ex != null && ex.getStackTrace() != null && ex.getStackTrace().length > 0) {
            stackTop = ex.getStackTrace()[0].toString();
        }
        attempts.add(new Attempt(
                Instant.now(), stateCode, modeKey, capability, priority,
                sourceType, parserKey, resolvedUrl,
                status,
                safe(message),
                exClass,
                stackTop
        ));
    }

    private static String safe(String s) {
        if (s == null) return null;
        return s.length() <= 2000 ? s : s.substring(0, 2000);
    }

    public String formatEndOfRunReport() {
        List<Attempt> failures = attempts.stream()
                .filter(a -> a.status() != AttemptStatus.SUCCESS)
                .toList();

        Map<AttemptStatus, Long> byStatus = failures.stream()
                .collect(Collectors.groupingBy(Attempt::status, Collectors.counting()));

        Map<String, Long> gamesFailingAll = attempts.stream()
                .collect(Collectors.groupingBy(
                        a -> a.stateCode() + ":" + a.modeKey() + ":" + a.capability(),
                        Collectors.collectingAndThen(Collectors.toList(), list -> {
                            boolean anySuccess = list.stream().anyMatch(a -> a.status() == AttemptStatus.SUCCESS);
                            return anySuccess ? 0L : 1L;
                        })
                ));

        long totalCapabilitiesWithNoSuccess = gamesFailingAll.values().stream().mapToLong(Long::longValue).sum();

        StringBuilder sb = new StringBuilder();
        sb.append("\n========== INGESTION RUN REPORT ==========\n");
        sb.append("runId: ").append(runId).append("\n");
        sb.append("attempts: ").append(attempts.size()).append("\n");
        sb.append("failures: ").append(failures.size()).append("\n");
        sb.append("capabilities with zero success: ").append(totalCapabilitiesWithNoSuccess).append("\n\n");

        sb.append("Failure counts by status:\n");
        List<AttemptStatus> sortedStatuses = new ArrayList<>(byStatus.keySet());
        sortedStatuses.sort(Comparator.comparing(Enum::name));
        for (AttemptStatus status : sortedStatuses) {
            sb.append(" - ").append(status).append(": ").append(byStatus.get(status)).append("\n");
        }

        sb.append("\nFailures (most recent first):\n");
        failures.stream()
                .sorted(Comparator.comparing(Attempt::timestamp).reversed())
                .limit(500) // keep console sane
                .forEach(a -> {
                    sb.append(" - [").append(a.status()).append("] ")
                            .append(a.stateCode()).append(" ").append(a.modeKey())
                            .append(" / ").append(a.capability())
                            .append(" (p").append(a.priority()).append(" ")
                            .append(a.sourceType()).append(" ")
                            .append(a.parserKey()).append(")\n")
                            .append("   url=").append(a.resolvedUrl()).append("\n");
                    if (a.message() != null) sb.append("   msg=").append(a.message()).append("\n");
                    if (a.exceptionClass() != null) sb.append("   ex=").append(a.exceptionClass()).append("\n");
                    if (a.stackTop() != null) sb.append("   at=").append(a.stackTop()).append("\n");
                });

        sb.append("=========================================\n");
        return sb.toString();
    }
}
