package com.lotteryapp.lottery.repository;

import com.lotteryapp.lottery.domain.batch.Ticket;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import javax.sql.DataSource;
import java.sql.*;
import java.util.List;

@Repository @RequiredArgsConstructor
public class PartialTicketWriter {
    private final JdbcTemplate jdbc;
    private final DataSource dataSource;

    public void insert(Ticket ticket) {
        if (!TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Ticket writes require the batch save transaction");
        Connection connection = DataSourceUtils.getConnection(dataSource);
        Savepoint checkpoint = null;
        try {
            checkpoint = connection.setSavepoint();
            GeneratedKeyHolder key = new GeneratedKeyHolder();
            jdbc.update(db -> {
                var statement = db.prepareStatement("""
                        insert into ticket (saved_batch_id, spec_number, ticket_number, play_type, exclude_last_draw_numbers)
                        values (?, ?, ?, ?, ?)
                        """, Statement.RETURN_GENERATED_KEYS);
                statement.setLong(1, ticket.getSavedBatch().getId());
                statement.setInt(2, ticket.getSpecNumber()); statement.setInt(3, ticket.getTicketNumber());
                statement.setString(4, ticket.getPlayType().name());
                statement.setBoolean(5, false);
                return statement;
            }, key);
            Number id = key.getKey();
            if (id == null) throw new IllegalStateException("Ticket insert did not return an ID");
            List<Object[]> picks = ticket.getPicks().stream().map(pick -> new Object[] {
                    id.longValue(), pick.getPoolType().name(), pick.getPosition(), pick.getNumberValue() }).toList();
            jdbc.batchUpdate("insert into ticket_pick (ticket_id, pool_type, position, number_value) values (?, ?, ?, ?)", picks);
            connection.releaseSavepoint(checkpoint);
            checkpoint = null;
            ticket.setId(id.longValue());
        } catch (RuntimeException error) {
            if (checkpoint != null) rollback(connection, checkpoint, error);
            throw error;
        } catch (SQLException error) {
            throw new IllegalStateException("Cannot establish or release the ticket savepoint; batch save must roll back", error);
        } finally {
            DataSourceUtils.releaseConnection(connection, dataSource);
        }
    }

    private void rollback(Connection connection, Savepoint checkpoint, RuntimeException original) {
        try { connection.rollback(checkpoint); connection.releaseSavepoint(checkpoint); }
        catch (SQLException failure) {
            original.addSuppressed(failure);
            throw new IllegalStateException("Ticket recovery failed; batch save must roll back", original);
        }
    }
}
