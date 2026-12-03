package com.lotteryapp.lottery.service;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

@Service @RequiredArgsConstructor
public class LegacyBatchCheckCleanupService {
    private final JdbcTemplate jdbc;
    @Transactional(propagation = Propagation.MANDATORY)
    public void deleteForBatch(Long id) {
        Boolean exists = jdbc.queryForObject("select count(*) > 0 from information_schema.tables where table_schema=database() and table_name='batch_check_record'", Boolean.class);
        if (Boolean.TRUE.equals(exists)) jdbc.update("delete from batch_check_record where saved_batch_id = ?", id);
    }
}
