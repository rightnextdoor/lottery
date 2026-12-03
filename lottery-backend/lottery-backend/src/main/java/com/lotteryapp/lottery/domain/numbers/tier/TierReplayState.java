package com.lotteryapp.lottery.domain.numbers.tier;

import com.lotteryapp.lottery.domain.draw.DrawResult;
import com.lotteryapp.lottery.domain.numbers.*;
import com.lotteryapp.lottery.dto.numberball.response.NumberBallResponse;
import com.lotteryapp.lottery.dto.tier.response.WinningTierResponse;
import lombok.*;
import java.time.LocalDate;
import java.util.*;

@Getter @Setter @NoArgsConstructor
public class TierReplayState {
    private List<NumberBallResponse> numbers = new ArrayList<>();

    public static TierReplayState initial(TierAnalysis analysis) {
        var state = new TierReplayState();
        state.addPool(analysis.getGameModeId(), PoolType.WHITE, analysis.getWhiteMin(), analysis.getWhiteMax());
        if (analysis.getRedPickCount() > 0)
            state.addPool(analysis.getGameModeId(), PoolType.RED, analysis.getRedMin(), analysis.getRedMax());
        return state;
    }

    private void addPool(Long game, PoolType pool, int min, int max) {
        for (long value = min; value <= max; value++) {
            numbers.add(new NumberBallResponse(null, game, pool, (int) value, null, 0, 0, Tier.COLD, StatusChange.NONE));
        }
    }

    public List<WinningTierResponse> classify(DrawResult draw, TierAnalysis analysis) {
        List<WinningTierResponse> winners = new ArrayList<>();
        for (PoolType pool : PoolType.values()) {
            var picks = draw.getPicks().stream().filter(p -> p.getPoolType() == pool)
                    .sorted(Comparator.comparingInt(p -> p.getPosition())).toList();
            int expected = pool == PoolType.WHITE ? analysis.getWhitePickCount() : analysis.getRedPickCount();
            if (picks.size() != expected) throw new IllegalArgumentException("Draw " + draw.getDrawDate() + " has an invalid " + pool + " count");
            Set<Integer> seen = new HashSet<>();
            boolean repeats = pool == PoolType.WHITE ? analysis.isWhiteAllowRepeats() : analysis.isRedAllowRepeats();
            for (int i = 0; i < picks.size(); i++) {
                var pick = picks.get(i);
                if (pick.getPosition() != i + 1 || (!repeats && !seen.add(pick.getNumberValue())))
                    throw new IllegalArgumentException("Draw " + draw.getDrawDate() + " has invalid positions or repeats");
                var number = find(pool, pick.getNumberValue());
                winners.add(new WinningTierResponse(pool, pick.getPosition(), pick.getNumberValue(), number.getTier()));
            }
        }
        return winners;
    }

    public void advance(List<WinningTierResponse> winners, LocalDate date, TierCutoffs cutoffs) {
        for (var winner : winners) {
            var number = find(winner.poolType(), winner.numberValue());
            number.setTierCount(Math.incrementExact(number.getTierCount()));
            number.setTotalCount(number.getTierCount());
            number.setLastDrawnDate(date);
        }
        var detached = numbers.stream().map(n -> NumberBall.builder()
                .poolType(n.getPoolType()).numberValue(n.getNumberValue()).lastDrawnDate(n.getLastDrawnDate())
                .totalCount(n.getTotalCount()).tierCount(n.getTierCount()).tier(n.getTier())
                .statusChange(n.getStatusChange()).build()).toList();
        NumberBallTierEngine.assignDrawnTiers(detached, cutoffs);
        for (int i = 0; i < numbers.size(); i++) {
            numbers.get(i).setTier(detached.get(i).getTier());
            numbers.get(i).setStatusChange(detached.get(i).getStatusChange());
        }
    }

    private NumberBallResponse find(PoolType pool, int value) {
        return numbers.stream().filter(n -> n.getPoolType() == pool && n.getNumberValue() == value).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Winning number is outside the active pool: " + pool + " " + value));
    }
}
