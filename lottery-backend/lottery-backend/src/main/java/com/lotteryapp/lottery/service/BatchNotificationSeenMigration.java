package com.lotteryapp.lottery.service;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@RequiredArgsConstructor
public class BatchNotificationSeenMigration {
    private final JdbcTemplate jdbc;
    private final PlatformTransactionManager transactions;
    private boolean initialized;

    public synchronized void initialize() {
        if (initialized) return;
        var transaction = new TransactionTemplate(transactions);
        transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        transaction.executeWithoutResult(status -> {
            Long legacy = jdbc.queryForObject("select count(*) from information_schema.tables where table_schema = database() and table_name = 'batch_inbox_state'", Long.class);
            Long column = jdbc.queryForObject("select count(*) from information_schema.columns where table_schema = database() and table_name = 'saved_batch' and column_name = 'ready_revision'", Long.class);
            if (legacy != null && legacy > 0 && column != null && column > 0) {
                jdbc.update("update saved_batch b set notification_seen = case when b.ready_revision is not null and b.ready_revision <= coalesce((select acknowledged_revision from batch_inbox_state where id = 1), 0) then true else false end where b.notification_seen is null");
            }
            jdbc.update("update saved_batch set notification_seen = false where notification_seen is null");
        });
        initialized = true;
    }
}
