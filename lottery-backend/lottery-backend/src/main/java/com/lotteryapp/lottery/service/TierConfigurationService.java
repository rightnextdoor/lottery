package com.lotteryapp.lottery.service;

import com.lotteryapp.common.exception.BadRequestException;
import com.lotteryapp.common.exception.NotFoundException;
import com.lotteryapp.lottery.domain.gamemode.Rules;
import com.lotteryapp.lottery.domain.numbers.tier.*;
import com.lotteryapp.lottery.dto.tier.request.ReplaceTierSettingsRequest;
import com.lotteryapp.lottery.dto.tier.response.*;
import com.lotteryapp.lottery.repository.*;
import lombok.RequiredArgsConstructor;
import jakarta.persistence.EntityManager;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.ArrayList;
import java.util.List;

@Service
@RequiredArgsConstructor
public class TierConfigurationService {
    private static final int MAX_PICK_COUNT = 100;
    private final GameModeRepository games;
    private final TierCombinationRepository combinations;
    private final TierAssignmentSettingsRepository settings;
    private final RuleChangeService ruleChanges;
    private final JdbcTemplate jdbc;
    private final ApplicationEventPublisher events;
    private final EntityManager entityManager;
    private final TierAnalysisInvalidationService tierInvalidation;

    @Transactional
    public TierCombinationsResponse combinations(Long gameModeId) {
        var game = ruleChanges.activateDueForGame(gameModeId);
        Rules rules = game.getRules();
        if (rules == null) throw new BadRequestException("Game rules are required to list tier combinations");
        validatePool(rules.getWhitePickCount(), rules.getWhiteMin(), rules.getWhiteMax(),
                rules.getWhiteAllowRepeats(), false);
        validatePool(rules.getRedPickCount(), rules.getRedMin(), rules.getRedMax(),
                rules.getRedAllowRepeats(), true);
        var main = ensureCombinations(rules.getWhitePickCount());
        var bonus = rules.getRedPickCount() == null || rules.getRedPickCount() == 0
                ? List.<TierCombinationResponse>of() : ensureCombinations(rules.getRedPickCount());
        return new TierCombinationsResponse(gameModeId, main, bonus);
    }

    private void validatePool(Integer count, Integer min, Integer max, Boolean repeats, boolean optional) {
        if (optional && (count == null || count == 0)) return;
        if (count == null || count < 1 || count > MAX_PICK_COUNT || min == null || max == null
                || min > max || (!Boolean.TRUE.equals(repeats) && count > (long) max - min + 1)) {
            throw new BadRequestException("Pool rules must have valid bounds and a pick count from 1 to " + MAX_PICK_COUNT);
        }
    }

    private List<TierCombinationResponse> ensureCombinations(int count) {
        var existing = combinations.findByPickCountOrderByHotCountDescMidCountDesc(count);
        int expected = (count + 1) * (count + 2) / 2;
        if (existing.size() != expected) {
            List<Object[]> rows = new ArrayList<>(expected);
            for (int hot = count; hot >= 0; hot--) {
                for (int mid = count - hot; mid >= 0; mid--) {
                    rows.add(new Object[]{count, hot, mid, count - hot - mid});
                }
            }
            jdbc.batchUpdate("""
                    insert into tier_combination (pick_count, hot_count, mid_count, cold_count)
                    values (?, ?, ?, ?)
                    on duplicate key update pick_count = values(pick_count)
                    """, rows);
            existing = combinations.findByPickCountOrderByHotCountDescMidCountDesc(count);
        }
        return existing.stream().map(TierCombinationResponse::from).toList();
    }

    @Transactional(readOnly = true)
    public TierSettingsResponse readSettings(Long gameModeId) {
        if (!games.existsById(gameModeId)) throw new NotFoundException("GameMode not found");
        return response(gameModeId, settings.findById(gameModeId).orElse(null), false);
    }

    @Transactional
    public TierSettingsResponse replaceSettings(ReplaceTierSettingsRequest request) {
        TierCutoffs cutoffs;
        try {
            cutoffs = TierCutoffs.resolve(request.hotPercent(), request.midPercent());
        } catch (IllegalArgumentException exception) {
            throw new BadRequestException(exception.getMessage());
        }
        var game = games.findLockedById(request.gameModeId())
                .orElseThrow(() -> new NotFoundException("GameMode not found"));
        var saved = settings.findById(game.getId()).orElse(null);
        boolean newSettings = saved == null;
        if (saved == null) saved = new TierAssignmentSettings(game);
        boolean changed = saved.replace(cutoffs);
        if (changed) {
            if (newSettings) entityManager.persist(saved);
            entityManager.flush();
            tierInvalidation.settingsChanged(game, saved);
            events.publishEvent(new TierAssignmentSettingsChanged(game.getId(), saved.getRevision()));
        }
        return response(game.getId(), saved, changed);
    }

    private TierSettingsResponse response(Long gameModeId, TierAssignmentSettings saved, boolean changed) {
        var cutoffs = saved == null ? TierCutoffs.defaultCutoffs()
                : new TierCutoffs(saved.getHotPercent(), saved.getMidPercent());
        return new TierSettingsResponse(gameModeId, cutoffs.hotPct(), cutoffs.midPct(), cutoffs.coldPct(),
                saved == null ? 0 : saved.getRevision(), changed);
    }
}
