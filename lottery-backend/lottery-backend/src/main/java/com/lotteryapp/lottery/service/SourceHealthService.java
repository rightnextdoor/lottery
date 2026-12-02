package com.lotteryapp.lottery.service;

import com.lotteryapp.common.exception.NotFoundException;
import com.lotteryapp.lottery.domain.source.*;
import com.lotteryapp.lottery.repository.SourceRepository;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class SourceHealthService {
    private final SourceRepository sourceRepository;

    @Value("${lottery.ingestion.failureThreshold:3}")
    private int failureThreshold;

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
    public void recordOutcome(Long _sourceId, SourceCapability _capability, boolean _success, String _reason) {
        Source source = sourceRepository.findLockedById(_sourceId)
                .orElseThrow(() -> new NotFoundException("Source not found"));
        SourceCapabilityHealth health = source.getCapabilityHealth().stream()
                .filter(item -> item.getCapability() == _capability).findFirst().orElseGet(() -> {
                    SourceCapabilityHealth item = new SourceCapabilityHealth();
                    item.setSource(source);
                    item.setCapability(_capability);
                    source.getCapabilityHealth().add(item);
                    return item;
                });
        Instant now = Instant.now();
        health.setLastAttemptAt(now);
        if (_success) {
            health.setConsecutiveFailures(0);
            health.setNeedsAttention(false);
            health.setLastSuccessAt(now);
            health.setLastFailureReason(null);
        } else {
            health.setConsecutiveFailures(Math.min(Integer.MAX_VALUE - 1, health.getConsecutiveFailures()) + 1);
            health.setNeedsAttention(health.getConsecutiveFailures() >= Math.max(1, failureThreshold));
            String reason = _reason == null ? "Retrieval failed" : _reason;
            health.setLastFailureReason(reason.substring(0, Math.min(reason.length(), 1000)));
        }
    }
}
