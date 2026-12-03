package com.lotteryapp.lottery.service;

import com.lotteryapp.common.exception.BadRequestException;
import com.lotteryapp.lottery.domain.gamemode.GameMode;
import com.lotteryapp.lottery.domain.numbers.tier.TierCombination;
import com.lotteryapp.lottery.repository.TierCombinationRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import java.util.*;

@Service @RequiredArgsConstructor
public class TicketSelectionService {
    private final TierCombinationRepository combinations;
    public record Selection(TierCombination main, TierCombination bonus) {}

    public Selection resolve(GameMode game, Long main, Long bonus) {
        if (game.getRules() == null) throw new BadRequestException("Active rules are required");
        int redCount = game.getRules().getRedPickCount() == null ? 0 : game.getRules().getRedPickCount();
        if (redCount == 0 && bonus != null) throw new BadRequestException("This game has no bonus pool");
        return new Selection(combination(main, game.getRules().getWhitePickCount()), combination(bonus, redCount));
    }

    private TierCombination combination(Long id, int picks) {
        if (id == null) return null;
        if (id <= 0) throw new BadRequestException("Combination IDs must be positive");
        var value = combinations.findById(id).orElseThrow(() -> new BadRequestException("Tier combination not found: " + id));
        if (value.getPickCount() != picks)
            throw new BadRequestException("Tier combination " + id + " requires " + value.getPickCount() + " picks; this pool requires " + picks);
        return value;
    }

    public Map<String, Object> snapshot(Selection selection, boolean exclude, boolean favor, Object playType) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("mainCombination", snapshot(selection.main()));
        result.put("bonusCombination", snapshot(selection.bonus()));
        result.put("excludeLastDrawNumbers", exclude);
        result.put("favorFrequentlyDrawnNumbers", favor);
        result.put("playType", playType);
        return result;
    }

    private Map<String, Object> snapshot(TierCombination value) {
        return value == null ? null : Map.of("id", value.getId(), "pickCount", value.getPickCount(),
                "hotCount", value.getHotCount(), "midCount", value.getMidCount(), "coldCount", value.getColdCount());
    }
}
