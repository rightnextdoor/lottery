package com.lotteryapp.lottery.service;

import com.lotteryapp.lottery.domain.numbers.tier.TierAnalysis;
import com.lotteryapp.lottery.dto.tier.request.TierAnalysisRequest;
import com.lotteryapp.lottery.repository.*;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;
import org.slf4j.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class TierAnalysisWorker {
    private static final Logger log = LoggerFactory.getLogger(TierAnalysisWorker.class);
    private final TierAnalysisCoordinator coordinator;
    private final TierAnalysisService service;
    private final TierAnalysisRepository analyses;
    private final GameModeRepository games;
    private final ThreadPoolTaskExecutor executor;
    private final Set<String> running = ConcurrentHashMap.newKeySet();
    private long recoveryCursor;
    private boolean recoveryComplete;

    public TierAnalysisWorker(TierAnalysisCoordinator coordinator, TierAnalysisService service,
            TierAnalysisRepository analyses, GameModeRepository games,
            @Qualifier("tierAnalysisExecutor") ThreadPoolTaskExecutor executor) {
        this.coordinator = coordinator; this.service = service; this.analyses = analyses;
        this.games = games; this.executor = executor;
    }

    @Scheduled(fixedDelay = 5000, initialDelay = 10000)
    public void poll() {
        for (String id : analyses.findDue(List.of(TierAnalysis.Status.QUEUED, TierAnalysis.Status.BUILDING,
                TierAnalysis.Status.WAITING_HISTORY, TierAnalysis.Status.FAILED), Instant.now(), PageRequest.of(0, 10))) {
            if (running.size() >= 2) return;
            if (!running.add(id)) continue;
            try { executor.execute(() -> run(id)); }
            catch (org.springframework.core.task.TaskRejectedException rejected) { running.remove(id); }
        }
    }

    @Scheduled(fixedDelay = 60000, initialDelay = 30000)
    public void defaults() {
        for (Long id : games.findTierDefaultCandidates(TierAnalysis.Status.STALE, PageRequest.of(0, 2))) {
            try {
                var slots = games.findTierSlotKeys(id);
                if (slots.isEmpty()) slots = List.of("DEFAULT");
                for (String slot : slots) {
                    var request = new TierAnalysisRequest();
                    request.setGameModeId(id); request.setDrawSlot(slot);
                    service.status(request);
                }
            } catch (RuntimeException error) { log.debug("Default tier analysis for game {} deferred: {}", id, error.getMessage()); }
        }
    }

    @Scheduled(fixedDelay = 10000, initialDelay = 1000)
    public void recover() {
        if (recoveryComplete) return;
        var gameIds = analyses.findMaintenanceGameIds(recoveryCursor, PageRequest.of(0, 2));
        if (gameIds.isEmpty()) { recoveryComplete = true; return; }
        for (Long id : gameIds) {
            try { coordinator.reconcile(id); }
            catch (org.springframework.dao.DataAccessException error) { throw error; }
            catch (RuntimeException error) { log.warn("Tier analysis recovery for game {} deferred: {}", id, error.getMessage()); }
            recoveryCursor = id;
        }
    }

    private void run(String id) {
        String token = UUID.randomUUID().toString();
        Long generation = null;
        try {
            generation = coordinator.claim(id, token);
            if (generation == null) return;
            int batches = 0;
            while (coordinator.step(id, token, generation)) {
                if (Thread.currentThread().isInterrupted()) return;
                if (++batches >= 100) return;
            }
        } catch (RuntimeException error) {
            log.warn("Tier analysis {} failed: {}", id, error.getMessage());
            try { if (generation != null) coordinator.failed(id, token, generation, error.getMessage()); }
            catch (RuntimeException recoveryError) { log.debug("Tier analysis will recover after its lease expires", recoveryError); }
        } finally {
            try { if (generation != null) coordinator.releaseWork(id, token, generation); }
            catch (RuntimeException error) { log.debug("Tier analysis lease will expire", error); }
            running.remove(id);
        }
    }
}
