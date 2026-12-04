package com.lotteryapp.lottery.service;

import com.lotteryapp.lottery.dto.batch.response.BatchNotificationResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Service
@RequiredArgsConstructor
@lombok.extern.slf4j.Slf4j
public class BatchNotificationStream {
    private final BatchInboxService inbox;
    private final BatchRetentionService retention;
    private final PlatformTransactionManager transactions;
    private final Set<SseEmitter> clients = ConcurrentHashMap.newKeySet();

    public synchronized SseEmitter subscribe() {
        var emitter = new SseEmitter(0L);
        emitter.onCompletion(() -> clients.remove(emitter));
        emitter.onTimeout(() -> clients.remove(emitter));
        emitter.onError(error -> clients.remove(emitter));
        clients.add(emitter);
        try {
            send(emitter, snapshot());
            sendRetention(emitter, retentionSnapshot());
        } catch (RuntimeException error) {
            clients.remove(emitter);
            emitter.completeWithError(error);
        }
        return emitter;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public synchronized void changed(BatchInboxService.NotificationChanged event) {
        if (clients.isEmpty()) return;
        try {
            var state = snapshot();
            clients.forEach(client -> send(client, state));
        } catch (RuntimeException error) {
            log.warn("Batch notification delivery failed; clients will recover state on reconnect", error);
            clients.forEach(SseEmitter::complete);
            clients.clear();
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public synchronized void retentionChanged(BatchRetentionService.RetentionChanged event) {
        if (clients.isEmpty()) return;
        try {
            var state = retentionSnapshot();
            clients.forEach(client -> sendRetention(client, state));
        } catch (RuntimeException error) {
            log.warn("Retention notification delivery failed; clients will recover on reconnect", error);
            clients.forEach(SseEmitter::complete);
            clients.clear();
        }
    }

    private com.lotteryapp.lottery.dto.batch.response.RetentionNotificationResponse retentionSnapshot() {
        var transaction = new TransactionTemplate(transactions);
        transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return transaction.execute(status -> retention.notificationState());
    }

    private void sendRetention(SseEmitter client, com.lotteryapp.lottery.dto.batch.response.RetentionNotificationResponse state) {
        try {
            client.send(SseEmitter.event().name("retention-review").data(state));
        } catch (IOException | IllegalStateException error) {
            clients.remove(client);
            client.complete();
        }
    }

    private BatchNotificationResponse snapshot() {
        var transaction = new TransactionTemplate(transactions);
        transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return transaction.execute(status -> inbox.notificationState());
    }

    private void send(SseEmitter client, BatchNotificationResponse state) {
        try {
            client.send(SseEmitter.event().name("batch-notification").data(state));
        } catch (IOException | IllegalStateException error) {
            clients.remove(client);
            client.complete();
        }
    }

    @Scheduled(fixedDelay = 25000)
    public void heartbeat() {
        clients.forEach(client -> {
            try {
                client.send(SseEmitter.event().comment("keep-alive"));
            } catch (IOException | IllegalStateException error) {
                clients.remove(client);
                client.complete();
            }
        });
    }
}
