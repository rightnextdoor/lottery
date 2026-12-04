package com.lotteryapp.lottery.service;

import com.lotteryapp.common.exception.*;
import com.lotteryapp.lottery.domain.batch.*;
import com.lotteryapp.lottery.dto.batch.response.BatchNotificationResponse;
import com.lotteryapp.lottery.repository.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.*;
import org.springframework.transaction.support.TransactionTemplate;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

@Service @RequiredArgsConstructor @Slf4j
public class BatchInboxService {
    private final SavedBatchRepository batches;
    private final DrawResultRepository draws;
    private final RuleChangeService rules;
    private final BatchAssignmentService assignments;
    private final LegacyBatchCheckCleanupService legacy;
    private final BatchNotificationSeenMigration seenMigration;
    private final PlatformTransactionManager transactions;
    private final org.springframework.context.ApplicationEventPublisher events;
    private final AtomicBoolean scanning = new AtomicBoolean();

    @Scheduled(fixedDelay = 60000, initialDelay = 10000)
    public void refresh() {
        seenMigration.initialize();
        if (!scanning.compareAndSet(false, true)) return;
        try {
            long after = 0;
            while (true) {
                final long boundary = after;
                var ids = new TransactionTemplate(transactions).execute(tx -> batches.scanIds(boundary, Set.of(BatchStatus.WAITING_FOR_DRAW, BatchStatus.WAITING_FOR_RESULTS, BatchStatus.NEEDS_CHECKING), PageRequest.of(0, 100)));
                if (ids == null || ids.isEmpty()) break;
                for (Long id : ids) {
                    try {
                        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
                            Long game = batches.gameIdForBatch(id).orElse(null);
                            if (game == null) return;
                            rules.activateDueForGame(game);
                            var batch = batches.findLockedById(id).orElse(null);
                            if (batch != null) reconcile(batch);
                        });
                    } catch (RuntimeException error) {
                        log.warn("Batch readiness could not refresh batch {}: {}", id, error.getClass().getSimpleName());
                    }
                }
                after = ids.get(ids.size() - 1);
            }
        } finally { scanning.set(false); }
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void reconcile(SavedBatch batch) {
        boolean legacyBatch = !batch.isAssignmentInitialized();
        assignments.initialize(batch);
        if (legacyBatch) legacy.deleteForBatch(batch.getId());
        if (batch.isGameRemoved() || batch.isInvalidRulesChanged() || batch.isMergeConflict() || batch.hasAssignedAttempt()
                || batch.getAssignedDrawDate() == null) return;
        if (assignments.dueAt(batch).isAfter(Instant.now())) {
            batch.setCheckStatus(BatchStatus.WAITING_FOR_DRAW); return;
        }
        boolean wasReady = batch.getCheckStatus() == BatchStatus.NEEDS_CHECKING;
        boolean available = draws.findByGameModeIdAndDrawDateAndDrawSlot(batch.getGameMode().getId(), batch.getAssignedDrawDate(), batch.getDrawSlot())
                .filter(draw -> Objects.equals(batch.getAssignedFormatVersion(), draw.getFormatVersion()) && !draw.getPicks().isEmpty()).isPresent();
        batch.setCheckStatus(available ? BatchStatus.NEEDS_CHECKING : BatchStatus.WAITING_FOR_RESULTS);
        if (available && !wasReady) {
            batch.setNotificationSeen(false);
            events.publishEvent(new NotificationChanged());
        }
    }

    @Transactional
    public BatchNotificationResponse notificationState() {
        seenMigration.initialize();
        return new BatchNotificationResponse(batches.hasUnseenReadyBatches());
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void markSeen(List<Long> ids) {
        seenMigration.initialize();
        if (!ids.isEmpty() && batches.markNotificationSeen(ids) > 0)
            events.publishEvent(new NotificationChanged());
    }

    public record NotificationChanged() {}

}
