package com.lotteryapp.lottery.service;

import com.lotteryapp.common.exception.*;
import com.lotteryapp.lottery.domain.batch.*;
import com.lotteryapp.lottery.dto.batch.response.BatchNotificationResponse;
import com.lotteryapp.lottery.repository.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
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
    private final BatchInboxStateRepository states;
    private final RuleChangeService rules;
    private final BatchAssignmentService assignments;
    private final LegacyBatchCheckCleanupService legacy;
    private final JdbcTemplate jdbc;
    private final jakarta.persistence.EntityManager entities;
    private final PlatformTransactionManager transactions;
    private final AtomicBoolean scanning = new AtomicBoolean();

    @Scheduled(fixedDelay = 60000, initialDelay = 10000)
    public void refresh() {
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
        boolean available = draws.findByGameModeIdAndDrawDateAndDrawSlot(batch.getGameMode().getId(), batch.getAssignedDrawDate(), batch.getDrawSlot())
                .filter(draw -> Objects.equals(batch.getAssignedFormatVersion(), draw.getFormatVersion()) && !draw.getPicks().isEmpty()).isPresent();
        batch.setCheckStatus(available ? BatchStatus.NEEDS_CHECKING : BatchStatus.WAITING_FOR_RESULTS);
        if (available && batch.getReadyRevision() == null) {
            var state = lock();
            state.setArrivalRevision(state.getArrivalRevision() + 1);
            batch.setReadyRevision(state.getArrivalRevision());
        }
    }

    private BatchInboxState lock() {
        jdbc.update("insert into batch_inbox_state (id, arrival_revision, acknowledged_revision) values (1,0,0) on duplicate key update id=values(id)");
        var state = states.lockState().orElseThrow();
        entities.refresh(state, jakarta.persistence.LockModeType.PESSIMISTIC_WRITE);
        return state;
    }

    @Transactional
    public BatchNotificationResponse notification() {
        var state = lock();
        return snapshot(state);
    }
    @Transactional
    public BatchNotificationResponse acknowledge(long through) {
        var state = lock();
        if (through < 0 || through > state.getArrivalRevision()) throw new BadRequestException("Invalid inbox acknowledgment revision");
        state.setAcknowledgedRevision(Math.max(state.getAcknowledgedRevision(), through));
        return snapshot(state);
    }
    private BatchNotificationResponse snapshot(BatchInboxState state) {
        return new BatchNotificationResponse(state.getArrivalRevision(), state.getAcknowledgedRevision(),
                state.getArrivalRevision() > state.getAcknowledgedRevision(),
                batches.countByCheckStatusAndInvalidRulesChangedFalseAndGameRemovedFalseAndMergeConflictFalse(BatchStatus.NEEDS_CHECKING));
    }
}
