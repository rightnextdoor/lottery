package com.lotteryapp.lottery.domain.batch.generator;

import com.lotteryapp.lottery.domain.numbers.*;
import java.util.*;

public class TicketGeneratorEngine {
    private record Candidate(int value, Tier tier, int count) {}

    public GeneratedBatch generate(GeneratorContext context, List<GeneratorSpec> specs) {
        Objects.requireNonNull(context, "context");
        if (specs == null || specs.isEmpty()) throw new IllegalArgumentException("specs is required");
        Random random = new Random();
        GeneratedBatch batch = new GeneratedBatch();
        for (int index = 0; index < specs.size(); index++) {
            var spec = specs.get(index);
            var output = new GeneratedSpecResult(index + 1, spec, context);
            var types = TicketGenerationRules.playTypes(context.rules(), spec.ticketCount(), spec.playTypeCounts(), random);
            for (int ticket = 1; ticket <= spec.ticketCount(); ticket++) {
                var white = pool(context, spec, PoolType.WHITE, random, output);
                var red = pool(context, spec, PoolType.RED, random, output);
                TicketGenerationRules.validatePicks(context.rules(), white, red);
                output.addTicket(new GeneratedSpecTicket(ticket, new GeneratedPicks(white, red), types.get(ticket - 1)));
            }
            if (!output.getWarnings().isEmpty()) batch.warn("Spec " + (index + 1) + ": see selection warnings.");
            batch.addSpecResult(output);
        }
        return batch;
    }

    private List<Integer> pool(GeneratorContext context, GeneratorSpec spec, PoolType pool,
            Random random, GeneratedSpecResult output) {
        var rules = context.rules();
        boolean main = pool == PoolType.WHITE;
        int count = main ? rules.getWhitePickCount() : rules.getRedPickCount() == null ? 0 : rules.getRedPickCount();
        if (count == 0) return List.of();
        int min = main ? rules.getWhiteMin() : rules.getRedMin();
        int max = main ? rules.getWhiteMax() : rules.getRedMax();
        boolean repeats = Boolean.TRUE.equals(main ? rules.getWhiteAllowRepeats() : rules.getRedAllowRepeats());
        boolean ordered = Boolean.TRUE.equals(main ? rules.getWhiteOrdered() : rules.getRedOrdered());
        var combination = main ? spec.mainCombination() : spec.bonusCombination();
        var excluded = context.excludeLastDrawNumbers()
                ? main ? context.excludedWhiteNumbers() : context.excludedRedNumbers() : Set.<Integer>of();
        List<Candidate> candidates = new ArrayList<>();
        if (combination == null) {
            for (long value = min; value <= max; value++) candidates.add(new Candidate((int) value, Tier.COLD, 0));
        } else {
            if (combination.getPickCount() != count) throw new IllegalArgumentException("Combination pick count does not match the pool");
            var balls = main ? context.whiteBalls() : context.redBalls();
            if (balls == null || balls.size() != (long) max - min + 1)
                throw new IllegalArgumentException("Requested tier analysis is not ready");
            for (var ball : balls) {
                if (ball.getNumberValue() < min || ball.getNumberValue() > max) continue;
                candidates.add(new Candidate(ball.getNumberValue(), ball.getTier() == null ? Tier.COLD : ball.getTier(),
                        ball.getTierCount() == null ? 0 : Math.max(0, ball.getTierCount())));
            }
        }
        var eligible = candidates.stream().filter(c -> !excluded.contains(c.value())).toList();
        List<Integer> picks = new ArrayList<>(count);
        boolean favor = combination != null && context.favorFrequentlyDrawnNumbers();
        if (combination == null) {
            fill(eligible, count, repeats, false, picks, random);
        } else {
            fillTier(Tier.HOT, combination.getHotCount(), eligible, repeats, favor, picks, random, pool, output);
            fillTier(Tier.MID, combination.getMidCount(), eligible, repeats, favor, picks, random, pool, output);
            fillTier(Tier.COLD, combination.getColdCount(), eligible, repeats, favor, picks, random, pool, output);
        }
        // Exhaust eligible candidates before reintroducing any excluded value.
        if (picks.size() < count) {
            int before = picks.size();
            fill(eligible, count - before, repeats, false, picks, random);
            if (picks.size() > before) output.warn(pool + ": tier shortages required random eligible numbers.");
        }
        if (picks.size() < count && !excluded.isEmpty()) {
            int before = picks.size();
            fill(candidates.stream().filter(c -> excluded.contains(c.value())).toList(),
                    count - before, repeats, false, picks, random);
            if (picks.size() > before) output.warn(pool + ": too few eligible numbers; remaining positions were filled randomly from excluded numbers.");
        }
        if (picks.size() != count) throw new IllegalArgumentException(pool + ": active rules cannot produce a full ticket");
        if (ordered) Collections.shuffle(picks, random); else Collections.sort(picks);
        return picks;
    }

    private void fillTier(Tier tier, int count, List<Candidate> eligible, boolean repeats, boolean favor,
            List<Integer> picks, Random random, PoolType pool, GeneratedSpecResult output) {
        var direct = eligible.stream().filter(c -> c.tier() == tier).toList();
        int before = picks.size();
        fill(direct, count, repeats, favor, picks, random);
        int remaining = count - (picks.size() - before);
        if (remaining == 0) return;
        if (tier == Tier.COLD) {
            fill(eligible, remaining, repeats, false, picks, random);
            output.warn(pool + ": tier COLD was short; remaining positions use random eligible numbers.");
            return;
        }
        List<Tier> fallback = switch (tier) {
            case HOT -> List.of(Tier.MID, Tier.COLD);
            case MID -> List.of(Tier.COLD);
            case COLD -> List.of(Tier.HOT, Tier.MID);
        };
        for (var next : fallback) {
            int size = picks.size();
            fill(eligible.stream().filter(c -> c.tier() == next).toList(), remaining, repeats, favor, picks, random);
            remaining -= picks.size() - size;
            if (remaining == 0) break;
        }
        output.warn(pool + ": tier " + tier + " was short; used fallback numbers.");
    }

    private void fill(List<Candidate> candidates, int count, boolean repeats, boolean favor,
            List<Integer> picks, Random random) {
        for (int position = 0; position < count; position++) {
            double total = 0;
            for (var candidate : candidates)
                if (repeats || !picks.contains(candidate.value())) total += favor ? 1.0 + candidate.count() : 1.0;
            if (total == 0) return;
            double roll = random.nextDouble() * total;
            for (var candidate : candidates) {
                if (!repeats && picks.contains(candidate.value())) continue;
                roll -= favor ? 1.0 + candidate.count() : 1.0;
                if (roll < 0) { picks.add(candidate.value()); break; }
            }
        }
    }
}
