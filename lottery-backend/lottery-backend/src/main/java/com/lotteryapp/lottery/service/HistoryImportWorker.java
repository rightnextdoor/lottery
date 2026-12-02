package com.lotteryapp.lottery.service;

import com.lotteryapp.lottery.domain.history.*;
import com.lotteryapp.lottery.domain.source.SourceCapability;
import com.lotteryapp.lottery.ingestion.IngestionService;
import com.lotteryapp.lottery.ingestion.model.*;
import com.lotteryapp.lottery.repository.*;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;
import org.slf4j.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

@Component @RequiredArgsConstructor
public class HistoryImportWorker {
    private static final Logger log = LoggerFactory.getLogger(HistoryImportWorker.class);
    private final ThreadPoolTaskExecutor historyImportExecutor;
    private final HistoryImportService imports;
    private final HistoryImportJobRepository jobs;
    private final GameModeRepository games;
    private final IngestionService ingestion;
    private final DrawService draws;
    private final ConcurrentMap<Long, HistoryImportService.Plan> active = new ConcurrentHashMap<>();
    private final Set<Long> submitted = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean scanning = new AtomicBoolean();
    @Value("${lottery.historyImport.maxAttempts:3}") private int maxAttempts;
    @Value("${lottery.historyImport.pageSize:200}") private int pageSize;

    @EventListener(ApplicationReadyEvent.class)
    public void startup() { poll(); }

    @Scheduled(fixedDelay = 15000, initialDelay = 15000)
    public void poll() {
        if (!scanning.compareAndSet(false, true)) return;
        try {
            // Database work only. Source downloads run on the separate bounded executor.
            for (var game : games.findAll()) {
                if (GameDataLease.busy(game)) continue;
                try { imports.queue(game.getId(), null, null, false); }
                catch (RuntimeException error) { log.warn("History setup for game {}: {}", game.getId(), GameCatalogService.shortError(error)); }
            }
            for (HistoryImportJob job : jobs.findAll()) {
                if (submitted.size() >= 2) break;
                if (!Set.of(HistoryImportStatus.WAITING_FOR_IMPORT, HistoryImportStatus.RETRY_WAIT, HistoryImportStatus.IMPORTING).contains(job.getStatus())) continue;
                if (HistoryImportService.running(job) || job.getRetryAt() != null && job.getRetryAt().isAfter(java.time.Instant.now())
                        || !submitted.add(job.getGameModeId())) continue;
                try {
                    historyImportExecutor.execute(() -> {
                        try { run(job.getGameModeId()); }
                        catch (RuntimeException error) {
                            log.warn("History job unavailable for game {}; saved progress will resume: {}",
                                    job.getGameModeId(), GameCatalogService.shortError(error));
                        }
                        finally { active.remove(job.getGameModeId()); submitted.remove(job.getGameModeId()); }
                    });
                } catch (RuntimeException error) { submitted.remove(job.getGameModeId()); throw error; }
            }
        } catch (RuntimeException error) { log.warn("History queue unavailable; will resume: {}", GameCatalogService.shortError(error)); }
        finally { scanning.set(false); }
    }
    @Scheduled(fixedDelay = 20000, initialDelay = 20000)
    public void heartbeat() {
        for (var plan : active.values()) {
            try { imports.heartbeat(plan); }
            catch (RuntimeException error) { log.warn("History progress heartbeat unavailable for game {}: {}", plan.gameModeId(), GameCatalogService.shortError(error)); }
        }
    }
    private void run(Long id) {
        HistoryImportService.Plan plan = imports.claim(id);
        if (plan == null) return;
        active.put(id, plan);
        Map<String, Object> details = new LinkedHashMap<>();
        boolean retryable = false;
        String reason = "HISTORY_GAPS_REMAIN", message = "Some expected draws are unavailable from the configured sources";
        try {
            if (plan.start() != null) {
                IngestionResult result = ingestion.retrieve(id, plan.stateCode(), SourceCapability.DRAW_HISTORY, plan.start(), plan.end());
                details.put("requestedStart", plan.start()); details.put("requestedEnd", plan.end());
                details.put("sourceReports", result.reports()); details.put("unresolvedRecords", result.unresolved().size());
                int size = Math.max(1, Math.min(1000, pageSize));
                int blocked = 0;
                for (int offset = 0; offset < result.draws().size(); offset += size)
                    blocked += draws.storeImportedHistory(plan, result.draws().subList(offset, Math.min(result.draws().size(), offset + size)));
                details.put("blockedStoredRecords", blocked);
                retryable = result.reports().stream().anyMatch(this::temporaryDownloadFailure);
                if (blocked > 0) {
                    retryable = false; reason = "STORED_FORMAT_REQUIRES_REVIEW";
                    message = "Existing draws with an unknown/different format were preserved and require review";
                } else if (result.draws().isEmpty()) {
                    reason = retryable ? "CONNECTION_INTERRUPTED" : "NO_NEW_DATA";
                    message = retryable ? "Connection failed; history import will retry within its attempt limit"
                            : "No additional applicable history was returned; inspect sources or retry manually";
                }
            }
            draws.rebuildImportedHistory(plan);
            imports.finish(plan, retryable, reason, message, details, Math.max(1, maxAttempts));
        } catch (HistoryImportLeaseLostException superseded) {
            log.info("History import superseded for game {}", id);
        } catch (RuntimeException error) {
            boolean temporary = temporaryFailure(error);
            details.put("error", GameCatalogService.shortError(error));
            details.put("exceptionType", error.getClass().getSimpleName());
            try {
                draws.rebuildImportedHistory(plan);
                imports.finish(plan, temporary, temporary ? "CONNECTION_INTERRUPTED" : "IMPORT_FAILED",
                        GameCatalogService.shortError(error), details, Math.max(1, maxAttempts));
            } catch (HistoryImportLeaseLostException superseded) {
                log.info("History recovery superseded for game {}", id);
            } catch (RuntimeException unavailable) {
                // Committed pages and the lease survive. A later poll resumes after lease expiration.
                log.warn("History checkpoint unavailable for game {}; will recover from saved draws: {}", id, GameCatalogService.shortError(unavailable));
            }
        }
    }
    private boolean temporaryDownloadFailure(EndpointReport report) {
        if (!report.stage().equals("DOWNLOAD") || report.outcome() != EndpointReport.Outcome.FAILED) return false;
        return temporaryMessage(String.join(" ", report.issues()));
    }
    private boolean temporaryFailure(Throwable error) {
        for (int depth = 0; error != null && depth < 20; depth++, error = error.getCause()) {
            if (error instanceof java.sql.SQLTransientException || error instanceof org.springframework.dao.TransientDataAccessException
                    || error instanceof org.springframework.dao.DataAccessResourceFailureException
                    || error instanceof java.net.SocketException || error instanceof java.net.http.HttpTimeoutException) return true;
            if (temporaryMessage(Objects.toString(error.getMessage(), ""))) return true;
        }
        return false;
    }
    private boolean temporaryMessage(String message) {
        String value = message.toLowerCase(Locale.ROOT);
        if (value.contains("certificate") || value.contains("pkix") || value.contains("unsupported")) return false;
        return value.matches("(?s).*status=(408|429|5[0-9]{2}).*") || value.contains("timeout") || value.contains("timed out")
                || value.contains("connection") || value.contains("unknownhost") || value.contains("no such host")
                || value.contains("network is unreachable") || value.contains("name or service not known")
                || value.contains("interrupted") || value.contains("failed to download content");
    }
}
