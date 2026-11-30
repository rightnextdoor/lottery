package com.lotteryapp.lottery.seed;

import com.lotteryapp.lottery.ingestion.IngestionIssueLog;
import org.slf4j.Logger;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public class SeedRunReport {

    public enum Level { INFO, WARN, ERROR }

    public static final class Issue {
        private final Instant at;
        private final Level level;
        private final String seedKey;
        private final String stage;
        private final String message;
        private final String exceptionClass;
        private final String exceptionMessage;
        private final String stackTrace;

        public Issue(
                Level level,
                String seedKey,
                String stage,
                String message,
                Throwable ex
        ) {
            this.at = Instant.now();
            this.level = level;
            this.seedKey = seedKey == null ? "UNKNOWN" : seedKey;
            this.stage = stage == null ? "UNKNOWN" : stage;
            this.message = message == null ? "" : message;

            if (ex == null) {
                this.exceptionClass = null;
                this.exceptionMessage = null;
                this.stackTrace = null;
            } else {
                this.exceptionClass = ex.getClass().getName();
                this.exceptionMessage = ex.getMessage();

                StringWriter sw = new StringWriter();
                ex.printStackTrace(new PrintWriter(sw));
                this.stackTrace = sw.toString();
            }
        }

        public Instant getAt() { return at; }
        public Level getLevel() { return level; }
        public String getSeedKey() { return seedKey; }
        public String getStage() { return stage; }
        public String getMessage() { return message; }
        public String getExceptionClass() { return exceptionClass; }
        public String getExceptionMessage() { return exceptionMessage; }
        public String getStackTrace() { return stackTrace; }
    }

    private final String runId = UUID.randomUUID().toString();
    private final IngestionIssueLog ingestionIssueLog = new IngestionIssueLog(runId);

    private final List<Issue> issues = new ArrayList<>();

    public String getRunId() {
        return runId;
    }

    public IngestionIssueLog getIngestionIssueLog() {
        return ingestionIssueLog;
    }

    public void info(String seedKey, String message) {
        issues.add(new Issue(Level.INFO, seedKey, "INFO", message, null));
    }

    public void warn(String seedKey, String message) {
        issues.add(new Issue(Level.WARN, seedKey, "WARN", message, null));
    }

    public void warn(String seedKey, String stage, String message) {
        issues.add(new Issue(Level.WARN, seedKey, stage, message, null));
    }

    public void error(String seedKey, String message) {
        issues.add(new Issue(Level.ERROR, seedKey, "ERROR", message, null));
    }

    public void error(String seedKey, String stage, String message) {
        issues.add(new Issue(Level.ERROR, seedKey, stage, message, null));
    }

    public void exception(String seedKey, String stage, String message, Throwable ex) {
        issues.add(new Issue(Level.ERROR, seedKey, stage, message, ex));
    }

    public boolean hasErrors() {
        return issues.stream().anyMatch(i -> i.getLevel() == Level.ERROR);
    }

    public void printSummary(Logger log) {
        long info = issues.stream().filter(i -> i.getLevel() == Level.INFO).count();
        long warn = issues.stream().filter(i -> i.getLevel() == Level.WARN).count();
        long err  = issues.stream().filter(i -> i.getLevel() == Level.ERROR).count();

        log.info("Seed Summary: {} info, {} warnings, {} errors", info, warn, err);

        for (Issue i : issues) {
            String prefix = "[" + i.getSeedKey() + "][" + i.getStage() + "]";
            switch (i.getLevel()) {
                case INFO -> log.info("{} {}", prefix, i.getMessage());
                case WARN -> log.warn("{} {}", prefix, i.getMessage());
                case ERROR -> {
                    if (i.getExceptionClass() == null) {
                        log.error("{} {}", prefix, i.getMessage());
                    } else {
                        log.error("{} {} | {}: {}", prefix, i.getMessage(), i.getExceptionClass(), i.getExceptionMessage());
                        log.error("{} stacktrace:\n{}", prefix, i.getStackTrace());
                    }
                }
            }
        }

        // If enrichment/ingestion recorded attempts, print the aggregated run report too.
        if (!ingestionIssueLog.getAttempts().isEmpty()) {
            log.info("\n{}", ingestionIssueLog.formatEndOfRunReport());
        }
    }
}
