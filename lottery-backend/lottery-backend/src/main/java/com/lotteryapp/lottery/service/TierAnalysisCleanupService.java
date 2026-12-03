package com.lotteryapp.lottery.service;

import com.lotteryapp.lottery.repository.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service @RequiredArgsConstructor
public class TierAnalysisCleanupService {
    private final DrawTierSnapshotRepository snapshots;
    private final TierCombinationStatsRepository statistics;
    private final TierAnalysisRepository analyses;

    @Transactional
    public void deleteForGame(Long gameModeId) {
        snapshots.deleteForGame(gameModeId);
        statistics.deleteForGame(gameModeId);
        analyses.deleteForGame(gameModeId);
    }
}
