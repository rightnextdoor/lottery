package com.lotteryapp.lottery.domain.batch;

import com.lotteryapp.lottery.domain.batch.generator.TicketGenerationRules;
import com.lotteryapp.lottery.domain.draw.*;
import com.lotteryapp.lottery.domain.gamemode.*;
import com.lotteryapp.lottery.domain.numbers.PoolType;
import java.util.*;

public final class TicketWinEvaluator {
    public record Evaluation(boolean won, int mainMatches, int bonusMatches) {}
    public Evaluation evaluate(Ticket ticket, DrawResult draw, Rules rules) {
        var white = ticketPicks(ticket, PoolType.WHITE);
        var red = ticketPicks(ticket, PoolType.RED);
        TicketGenerationRules.validatePicks(rules, white, red);
        var type = TicketGenerationRules.savedPlayType(rules, ticket.getPlayType());
        validateDraw(draw, rules);
        var winningWhite = drawPicks(draw, PoolType.WHITE);
        var winningRed = drawPicks(draw, PoolType.RED);
        int main = matches(white, winningWhite, type != PlayType.BOX && Boolean.TRUE.equals(rules.getWhiteOrdered()));
        int bonus = matches(red, winningRed, Boolean.TRUE.equals(rules.getRedOrdered()));
        boolean won = rules.getWinningConditions().stream().anyMatch(c -> c.getPlayType() == type
                && c.getWhiteMatches() == main && c.getRedMatches() == bonus);
        return new Evaluation(won, main, bonus);
    }
    public void validateDraw(DrawResult draw, Rules rules) {
        try { TicketGenerationRules.validatePicks(rules, drawPicks(draw, PoolType.WHITE), drawPicks(draw, PoolType.RED)); }
        catch (IllegalArgumentException error) { throw new InvalidDrawException("Stored draw result is invalid: " + error.getMessage()); }
    }
    public static class InvalidDrawException extends IllegalArgumentException {
        public InvalidDrawException(String message) { super(message); }
    }

    private List<Integer> ticketPicks(Ticket ticket, PoolType pool) {
        var picks = ticket.getPicks().stream().filter(p -> p.getPoolType() == pool)
                .sorted(Comparator.comparing(TicketPick::getPosition, Comparator.nullsLast(Integer::compareTo))).toList();
        List<Integer> values = new ArrayList<>();
        for (int i = 0; i < picks.size(); i++) {
            if (!Objects.equals(picks.get(i).getPosition(), i + 1)) throw new IllegalArgumentException("Ticket pick positions are missing or invalid");
            values.add(picks.get(i).getNumberValue());
        }
        return values;
    }
    private List<Integer> drawPicks(DrawResult draw, PoolType pool) {
        var picks = draw.getPicks().stream().filter(p -> p.getPoolType() == pool)
                .sorted(Comparator.comparing(DrawPick::getPosition, Comparator.nullsLast(Integer::compareTo))).toList();
        List<Integer> values = new ArrayList<>();
        for (int i = 0; i < picks.size(); i++) {
            if (!Objects.equals(picks.get(i).getPosition(), i + 1)) throw new IllegalArgumentException("Draw pick positions are missing or invalid");
            values.add(picks.get(i).getNumberValue());
        }
        return values;
    }
    private int matches(List<Integer> values, List<Integer> winners, boolean ordered) {
        if (ordered) {
            int count = 0;
            for (int i = 0; i < values.size(); i++) if (Objects.equals(values.get(i), winners.get(i))) count++;
            return count;
        }
        Map<Integer, Integer> counts = new HashMap<>();
        winners.forEach(value -> counts.merge(value, 1, Integer::sum));
        int matched = 0;
        for (var value : values) {
            int available = counts.getOrDefault(value, 0);
            if (available > 0) { matched++; counts.put(value, available - 1); }
        }
        return matched;
    }
}
