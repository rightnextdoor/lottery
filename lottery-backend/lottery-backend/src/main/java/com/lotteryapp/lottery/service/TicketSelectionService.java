package com.lotteryapp.lottery.service;

import com.lotteryapp.common.exception.BadRequestException;
import com.lotteryapp.lottery.domain.gamemode.GameMode;
import com.lotteryapp.lottery.domain.group.TicketGroup;
import com.lotteryapp.lottery.domain.numbers.*;
import com.lotteryapp.lottery.domain.numbers.tier.TierCombination;
import com.lotteryapp.lottery.repository.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import java.util.*;

@Service @RequiredArgsConstructor
public class TicketSelectionService {
    private final TicketGroupRepository groups;
    private final TierCombinationRepository combinations;

    public record Selection(TicketGroup white, TicketGroup red, TierCombination main, TierCombination bonus) {}

    public Selection resolve(GameMode game, Long whiteGroup, Long redGroup, Long main, Long bonus) {
        if (whiteGroup != null && main != null || redGroup != null && bonus != null)
            throw new BadRequestException("Choose a combination ID or a legacy group ID for each pool, not both");
        if (game.getRules() == null) throw new BadRequestException("Active rules are required");
        int redCount = game.getRules().getRedPickCount() == null ? 0 : game.getRules().getRedPickCount();
        if (redCount == 0 && (redGroup != null || bonus != null))
            throw new BadRequestException("This game has no bonus pool");
        return new Selection(group(whiteGroup, game.getId(), PoolType.WHITE),
                group(redGroup, game.getId(), PoolType.RED),
                combination(main, game.getRules().getWhitePickCount()), combination(bonus, redCount));
    }

    private TierCombination combination(Long id, int picks) {
        if (id == null) return null;
        if (id <= 0) throw new BadRequestException("Combination IDs must be positive");
        var combination = combinations.findById(id).orElseThrow(() -> new BadRequestException("Tier combination not found: " + id));
        if (combination.getPickCount() != picks)
            throw new BadRequestException("Tier combination " + id + " requires " + combination.getPickCount() + " picks; this pool requires " + picks);
        return combination;
    }

    private TicketGroup group(Long id, Long gameId, PoolType pool) {
        if (id == null) return null;
        if (id <= 0) throw new BadRequestException("Legacy group IDs must be positive");
        var group = groups.findById(id).orElseThrow(() -> new BadRequestException("Legacy ticket group not found: " + id));
        if (!gameId.equals(group.getGameMode().getId()) || group.getPoolType() != pool)
            throw new BadRequestException("Legacy group must belong to the selected game and pool");
        return group;
    }

    public Map<String, Object> snapshot(Selection selection, boolean exclude, Object playType) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("mainCombination", combinationSnapshot(selection.main()));
        result.put("bonusCombination", combinationSnapshot(selection.bonus()));
        result.put("whiteGroup", groupSnapshot(selection.white()));
        result.put("redGroup", groupSnapshot(selection.red()));
        result.put("excludeLastDrawNumbers", exclude); result.put("playType", playType);
        return result;
    }

    private Map<String, Object> combinationSnapshot(TierCombination combination) {
        return combination == null ? null : Map.of("id", combination.getId(), "pickCount", combination.getPickCount(),
                "hotCount", combination.getHotCount(), "midCount", combination.getMidCount(), "coldCount", combination.getColdCount());
    }

    private Map<String, Object> groupSnapshot(TicketGroup group) {
        if (group == null) return null;
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", group.getId()); result.put("groupMode", group.getGroupMode());
        result.put("hotCount", group.getHotCount()); result.put("midCount", group.getMidCount()); result.put("coldCount", group.getColdCount());
        result.put("hotPct", group.getHotPct()); result.put("midPct", group.getMidPct()); result.put("coldPct", group.getColdPct());
        return result;
    }
}
