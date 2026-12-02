package com.lotteryapp.lottery.service;

import com.lotteryapp.lottery.domain.history.SynchronizationJob.*;
import com.lotteryapp.lottery.domain.source.SourceCapability;
import com.lotteryapp.lottery.ingestion.IngestionService;
import com.lotteryapp.lottery.ingestion.model.IngestionResult;
import com.lotteryapp.lottery.repository.*;
import lombok.RequiredArgsConstructor;
import org.slf4j.*;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

@Component @RequiredArgsConstructor
public class SynchronizationWorker {
    private static final Logger log = LoggerFactory.getLogger(SynchronizationWorker.class);
    private final ThreadPoolTaskExecutor synchronizationExecutor;
    private final SynchronizationService synchronization;
    private final SynchronizationJobRepository jobs;
    private final GameModeRepository games;
    private final IngestionService ingestion;
    private final DrawService draws;
    private final Set<String> submitted = ConcurrentHashMap.newKeySet();
    private final ConcurrentMap<String, SynchronizationService.Plan> active = new ConcurrentHashMap<>();
    private final AtomicBoolean scanning = new AtomicBoolean();

    @EventListener(ApplicationReadyEvent.class)
    public void startup() { poll(); }

    @Scheduled(fixedDelay = 15000, initialDelay = 15000)
    public void poll() {
        if (!scanning.compareAndSet(false, true)) return;
        try {
            for (var mode : games.findAll()) {
                if (GameDataLease.busy(mode)) continue;
                try { synchronization.discover(mode.getId()); }
                catch (RuntimeException error) { log.warn("Publication setup for game {}: {}", mode.getId(), GameCatalogService.shortError(error)); }
            }
            var due = jobs.findDue(Set.of(Status.WAITING, Status.WAITING_PUBLICATION, Status.RUNNING), Instant.now(),
                    org.springframework.data.domain.PageRequest.of(0, 100));
            Set<Long> selectedGames = new HashSet<>();
            for (var job : due) {
                if (submitted.size() >= 2) break;
                if (!selectedGames.add(job.getGameModeId())) continue;
                if (!submitted.add(job.getId())) continue;
                try { synchronizationExecutor.execute(() -> {
                    try { run(job.getId()); }
                    catch (RuntimeException error) { log.warn("Synchronization {} interrupted; saved progress retained: {}", job.getId(), GameCatalogService.shortError(error)); }
                    finally { active.remove(job.getId()); submitted.remove(job.getId()); }
                }); } catch (RuntimeException error) { submitted.remove(job.getId()); throw error; }
            }
        } catch (RuntimeException error) { log.warn("Synchronization queue unavailable: {}", GameCatalogService.shortError(error)); }
        finally { scanning.set(false); }
    }

    @Scheduled(fixedDelay = 20000, initialDelay = 20000)
    public void heartbeat() {
        for (var plan : active.values()) {
            try { synchronization.heartbeat(plan); }
            catch (RuntimeException error) { log.warn("Synchronization heartbeat {}: {}", plan.id(), GameCatalogService.shortError(error)); }
        }
    }

    private void run(String id) {
        var plan = synchronization.claim(id);
        if (plan == null) return;
        active.put(id, plan);
        IngestionResult result = null;
        String failure = null;
        try {
            if (!plan.recoverOnly()) result = ingestion.retrieve(plan.gameModeId(), plan.stateCode(), plan.capability(), plan.start(), plan.end(), plan.slot());
            if (result != null && (plan.capability() == SourceCapability.DRAW_BY_DATE || plan.capability() == SourceCapability.DRAW_LATEST || plan.kind() == Kind.RECHECK)) {
                for (var incoming : result.draws()) {
                    try { draws.storeSynchronizedDraw(plan, incoming); }
                    catch (HistoryImportLeaseLostException superseded) { throw superseded; }
                    catch (RuntimeException error) {
                        synchronization.recordFailure(plan, incoming.getDrawDate() + "/" + incoming.getDrawSlot() + ": " + GameCatalogService.shortError(error));
                    }
                }
            }
        } catch (HistoryImportLeaseLostException superseded) {
            log.info("Synchronization {} superseded", id); return;
        } catch (RuntimeException error) { failure = GameCatalogService.shortError(error); }
        try {
            draws.rebuildSynchronizedHistory(plan);
            synchronization.finish(plan, result, failure);
        } catch (HistoryImportLeaseLostException superseded) { log.info("Synchronization {} superseded", id); }
    }
}
