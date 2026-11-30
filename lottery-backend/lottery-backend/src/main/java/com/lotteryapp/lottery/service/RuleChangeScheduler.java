package com.lotteryapp.lottery.service;

import com.lotteryapp.lottery.domain.gamemode.RuleChange.Status;

import com.lotteryapp.lottery.repository.RuleChangeRepository;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.*;
import java.time.LocalDate;
import java.time.ZoneOffset;

@Configuration
@EnableScheduling
@RequiredArgsConstructor
public class RuleChangeScheduler {
    private static final Logger log = LoggerFactory.getLogger(RuleChangeScheduler.class);
    private final RuleChangeRepository repository;
    private final RuleChangeService changeService;

    @Scheduled(fixedDelay = 60000, initialDelay = 60000)
    public void activateDueChanges() {
        for (Long gameId : repository.findDueGameIds(
                Status.PENDING,
                LocalDate.now(ZoneOffset.UTC).plusDays(1))) {
            try {
                changeService.activateDueForGame(gameId);
            } catch (RuntimeException exception) {
                log.error("Rule activation failed for game {}. The transaction was rolled back.", gameId, exception);
            }
        }
    }
}
