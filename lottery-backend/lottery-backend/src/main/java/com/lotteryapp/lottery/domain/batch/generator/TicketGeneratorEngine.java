package com.lotteryapp.lottery.domain.batch.generator;

import com.lotteryapp.lottery.domain.gamemode.Rules;
import com.lotteryapp.lottery.domain.group.GroupMode;
import com.lotteryapp.lottery.domain.group.TicketGroup;
import com.lotteryapp.lottery.domain.numbers.NumberBall;
import com.lotteryapp.lottery.domain.numbers.PoolType;
import com.lotteryapp.lottery.domain.numbers.Tier;

import java.util.*;
import java.util.stream.Collectors;

public class TicketGeneratorEngine {

    /**
     * Generate preview-only tickets grouped by specResults.
     * No DB ids are produced here.
     */
    public GeneratedBatch generate(GeneratorContext ctx, List<GeneratorSpec> specs) {
        Objects.requireNonNull(ctx, "ctx");
        if (specs == null || specs.isEmpty()) throw new IllegalArgumentException("specs is required");

        Random rng = (ctx.options().randomSeed() == null)
                ? new Random()
                : new Random(ctx.options().randomSeed());

        GeneratedBatch out = new GeneratedBatch();

        for (int s = 0; s < specs.size(); s++) {
            int specNumber = s + 1;
            GeneratorSpec spec = specs.get(s);

            GeneratedSpecResult specOut = new GeneratedSpecResult(
                    specNumber,
                    spec.ticketCount(),
                    spec.whiteGroupId(),
                    spec.redGroupId(),
                    spec.excludeLastDrawNumbers(),
                    spec.mainCombination() == null ? null : spec.mainCombination().getId(),
                    spec.bonusCombination() == null ? null : spec.bonusCombination().getId()
            );

            // usedCounts resets PER SPEC (anti-dominance per spec)
            Map<PoolType, Map<Integer, Integer>> usedCounts = new EnumMap<>(PoolType.class);
            usedCounts.put(PoolType.WHITE, new HashMap<>());
            usedCounts.put(PoolType.RED, new HashMap<>());

            var playTypes = TicketGenerationRules.playTypes(ctx.rules(), spec.ticketCount(), spec.playTypeCounts(), rng);
            for (int t = 1; t <= spec.ticketCount(); t++) {
                List<Integer> whites = generatePool(ctx, spec, PoolType.WHITE, rng, usedCounts, specOut);
                List<Integer> reds = generatePool(ctx, spec, PoolType.RED, rng, usedCounts, specOut);

                TicketGenerationRules.validatePicks(ctx.rules(), whites, reds);
                specOut.addTicket(new GeneratedSpecTicket(
                        t,
                        new GeneratedPicks(whites, reds),
                        playTypes.get(t - 1)
                ));
            }

            // Promote spec warnings to batch warnings (helps UI show “something happened”)
            if (!specOut.getWarnings().isEmpty()) {
                out.warn("Spec " + specNumber + ": one or more requested selections required a fallback; see spec warnings.");
            }

            out.addSpecResult(specOut);
        }

        return out;
    }

    private List<Integer> generatePool(
            GeneratorContext ctx,
            GeneratorSpec spec,
            PoolType poolType,
            Random rng,
            Map<PoolType, Map<Integer, Integer>> usedCounts,
            GeneratedSpecResult specOut
    ) {
        Rules rules = ctx.rules();

        int min = (poolType == PoolType.WHITE) ? rules.getWhiteMin() : safeInt(rules.getRedMin());
        int max = (poolType == PoolType.WHITE) ? rules.getWhiteMax() : safeInt(rules.getRedMax());
        int pickCount = (poolType == PoolType.WHITE) ? rules.getWhitePickCount() : safeInt(rules.getRedPickCount());

        if (pickCount <= 0) return List.of();

        boolean ordered = (poolType == PoolType.WHITE) ? bool(rules.getWhiteOrdered()) : bool(rules.getRedOrdered());
        boolean allowRepeats = (poolType == PoolType.WHITE) ? bool(rules.getWhiteAllowRepeats()) : bool(rules.getRedAllowRepeats());

        Set<Integer> excluded = spec.excludedFor(poolType);

        // Decide per pool:
        // - if group missing => quick pick
        // - if group present => weighted for this pool
        var combination = spec.combinationFor(poolType);
        if (combination != null) {
            if (combination.getPickCount() != pickCount) throw new IllegalArgumentException("Combination pick count does not match the pool");
            var analyzed = poolType == PoolType.WHITE ? ctx.analyzedWhiteBalls() : ctx.analyzedRedBalls();
            if (analyzed == null) throw new IllegalArgumentException("Requested tier analysis is not ready");
            var valid = analyzed.stream().filter(b -> b.getNumberValue() >= min && b.getNumberValue() <= max).toList();
            var buckets = TierBuckets.fromNumberBalls(valid, excluded);
            return combinationCount(poolType, pickCount, allowRepeats, ordered,
                    combination.getHotCount(), combination.getMidCount(), combination.getColdCount(),
                    buckets, rng, usedCounts.get(poolType), ctx.options(), specOut);
        }
        TicketGroup group = spec.groupFor(poolType);
        if (group == null) {
            return quickPick(min, max, pickCount, allowRepeats, ordered, excluded, rng, specOut, poolType);
        }

        if (group.getPoolType() != poolType) {
            throw new IllegalArgumentException("Legacy group pool does not match the requested pool");
        }

        List<NumberBall> balls = (poolType == PoolType.WHITE) ? ctx.whiteBalls() : ctx.redBalls();
        if (balls == null) {
            throw new IllegalArgumentException("Legacy tier inventory is unavailable");
        }

        TierBuckets buckets = TierBuckets.fromNumberBalls(balls.stream()
                .filter(b -> b.getNumberValue() >= min && b.getNumberValue() <= max).toList(), excluded);

        if (group.getGroupMode() == GroupMode.COUNT) {
            return groupWeightedCount(
                    poolType, pickCount, allowRepeats, ordered,
                    group, buckets, rng, usedCounts.get(poolType), ctx.options(), specOut
            );
        }

        return groupWeightedPercent(
                poolType, pickCount, allowRepeats, ordered,
                group, buckets, rng, usedCounts.get(poolType), ctx.options(), specOut
        );
    }

    // -------------------------
    // QUICK PICK
    // -------------------------

    private List<Integer> quickPick(
            int min,
            int max,
            int pickCount,
            boolean allowRepeats,
            boolean ordered,
            Set<Integer> excluded,
            Random rng,
            GeneratedSpecResult specOut,
            PoolType poolType
    ) {
        List<Integer> candidates = new ArrayList<>();
        for (long v = min; v <= max; v++) {
            if (!excluded.contains((int) v)) candidates.add((int) v);
        }

        if (!allowRepeats && candidates.size() < pickCount) {
            specOut.warn(poolType + ": exclusions made quick pick impossible; relaxing exclusions for this pool.");
            candidates.clear();
            for (long v = min; v <= max; v++) candidates.add((int) v);
        }

        if (candidates.isEmpty()) {
            specOut.warn(poolType + ": no candidates available; relaxing exclusions for this pool.");
            for (long v = min; v <= max; v++) candidates.add((int) v);
        }

        if (candidates.isEmpty() || !allowRepeats && candidates.size() < pickCount)
            throw new IllegalArgumentException(poolType + ": active rules cannot produce a full ticket");
        List<Integer> picks = new ArrayList<>(pickCount);

        if (allowRepeats) {
            for (int i = 0; i < pickCount; i++) {
                picks.add(candidates.get(rng.nextInt(candidates.size())));
            }
        } else {
            Collections.shuffle(candidates, rng);
            picks.addAll(candidates.subList(0, pickCount));
        }

        finishOrder(picks, ordered, rng);

        return picks;
    }

    // -------------------------
    // GROUP WEIGHTED: COUNT
    // -------------------------

    private List<Integer> groupWeightedCount(
            PoolType poolType,
            int pickCount,
            boolean allowRepeats,
            boolean ordered,
            TicketGroup group,
            TierBuckets buckets,
            Random rng,
            Map<Integer, Integer> usedCount,
            GeneratorOptions options,
            GeneratedSpecResult specOut
    ) {
        int hot = Math.max(0, safeNullable(group.getHotCount()));
        int mid = Math.max(0, safeNullable(group.getMidCount()));
        int cold = Math.max(0, safeNullable(group.getColdCount()));
        if ((long) hot + mid + cold != pickCount)
            specOut.warn(poolType + ": legacy COUNT mix adjusted to the active pick count.");
        hot = Math.min(hot, pickCount);
        mid = Math.min(mid, pickCount - hot);
        cold = pickCount - hot - mid;
        return combinationCount(poolType, pickCount, allowRepeats, ordered, hot, mid, cold,
                buckets, rng, usedCount, options, specOut);
    }

    private List<Integer> combinationCount(PoolType pool, int picksRequired, boolean repeats, boolean ordered,
            int hot, int mid, int cold, TierBuckets buckets, Random rng, Map<Integer, Integer> used,
            GeneratorOptions options, GeneratedSpecResult output) {
        int available = buckets.hot.size() + buckets.mid.size() + buckets.cold.size();
        if (available == 0 || !repeats && available < picksRequired)
            throw new IllegalArgumentException(pool + ": not enough eligible numbers after exclusions");
        List<Integer> picks = new ArrayList<>(picksRequired);
        pickFromTierWithFallback(pool, Tier.HOT, hot, repeats, picks, buckets, rng, used, options, output);
        pickFromTierWithFallback(pool, Tier.MID, mid, repeats, picks, buckets, rng, used, options, output);
        pickFromTierWithFallback(pool, Tier.COLD, cold, repeats, picks, buckets, rng, used, options, output);
        if (picks.size() != picksRequired)
            throw new IllegalArgumentException(pool + ": unable to produce the complete requested ticket");
        finishOrder(picks, ordered, rng);
        return picks;
    }

    private void pickFromTierWithFallback(
            PoolType poolType,
            Tier tier,
            int count,
            boolean allowRepeats,
            List<Integer> picks,
            TierBuckets buckets,
            Random rng,
            Map<Integer, Integer> usedCount,
            GeneratorOptions options,
            GeneratedSpecResult specOut
    ) {
        for (int i = 0; i < count; i++) {
            boolean ok = switch (tier) {
                case HOT -> pickOneWeighted(poolType, allowRepeats, picks, buckets.hot, rng, usedCount, options);
                case MID -> pickOneWeighted(poolType, allowRepeats, picks, buckets.mid, rng, usedCount, options);
                case COLD -> pickOneWeighted(poolType, allowRepeats, picks, buckets.cold, rng, usedCount, options);
            };

            if (ok) continue;

            boolean fallbackOk = switch (tier) {
                case HOT -> pickOneWeighted(poolType, allowRepeats, picks, buckets.mid, rng, usedCount, options)
                        || pickOneWeighted(poolType, allowRepeats, picks, buckets.cold, rng, usedCount, options);
                case MID -> pickOneWeighted(poolType, allowRepeats, picks, buckets.cold, rng, usedCount, options);
                case COLD -> pickOneWeighted(poolType, allowRepeats, picks, buckets.all(), rng, usedCount, options);
            };

            if (!fallbackOk) {
                throw new IllegalArgumentException(poolType + ": cannot fill tier " + tier + " using its allowed fallback tiers");
            }
            specOut.warn(poolType + ": tier " + tier + " was short; used its fallback tiers.");
        }
    }

    // -------------------------
    // GROUP WEIGHTED: PERCENT
    // -------------------------

    private List<Integer> groupWeightedPercent(
            PoolType poolType,
            int pickCount,
            boolean allowRepeats,
            boolean ordered,
            TicketGroup group,
            TierBuckets buckets,
            Random rng,
            Map<Integer, Integer> usedCount,
            GeneratorOptions options,
            GeneratedSpecResult specOut
    ) {
        int hotPct = clampPct(group.getHotPct());
        int midPct = clampPct(group.getMidPct());
        int coldPct = clampPct(group.getColdPct());

        if (hotPct + midPct + coldPct != 100) {
            specOut.warn(poolType + ": PERCENT group does not sum to 100; renormalizing.");
            int sum = hotPct + midPct + coldPct;
            if (sum <= 0) {
                specOut.warn(poolType + ": all percentages are 0; treating pool as quick pick (all cold).");
                return quickPickFallbackFromBuckets(poolType, pickCount, allowRepeats, ordered, buckets, rng, specOut);
            }
            hotPct = (int) Math.round(hotPct * 100.0 / sum);
            midPct = (int) Math.round(midPct * 100.0 / sum);
            coldPct = 100 - hotPct - midPct;
        }

        List<Integer> picks = new ArrayList<>(pickCount);

        for (int i = 0; i < pickCount; i++) {
            Tier chosen = rollTier(hotPct, midPct, rng);

            boolean ok = switch (chosen) {
                case HOT -> pickOneWeighted(poolType, allowRepeats, picks, buckets.hot, rng, usedCount, options)
                        || pickOneWeighted(poolType, allowRepeats, picks, buckets.mid, rng, usedCount, options)
                        || pickOneWeighted(poolType, allowRepeats, picks, buckets.cold, rng, usedCount, options);
                case MID -> pickOneWeighted(poolType, allowRepeats, picks, buckets.mid, rng, usedCount, options)
                        || pickOneWeighted(poolType, allowRepeats, picks, buckets.cold, rng, usedCount, options);
                case COLD -> pickOneWeighted(poolType, allowRepeats, picks, buckets.cold, rng, usedCount, options);
            };

            if (!ok) {
                specOut.warn(poolType + ": no candidates available while picking by percent; treating pool as quick pick.");
                return quickPickFallbackFromBuckets(poolType, pickCount, allowRepeats, ordered, buckets, rng, specOut);
            }
        }

        finishOrder(picks, ordered, rng);
        return picks;
    }

    private Tier rollTier(int hotPct, int midPct, Random rng) {
        int r = rng.nextInt(100);
        if (r < hotPct) return Tier.HOT;
        if (r < hotPct + midPct) return Tier.MID;
        return Tier.COLD;
    }

    // -------------------------
    // Weighted pick core
    // -------------------------

    private boolean pickOneWeighted(
            PoolType poolType,
            boolean allowRepeats,
            List<Integer> currentPicks,
            List<NumberBall> candidates,
            Random rng,
            Map<Integer, Integer> usedCount,
            GeneratorOptions options
    ) {
        if (candidates == null || candidates.isEmpty()) return false;

        List<NumberBall> usable = candidates;
        if (!allowRepeats) {
            Set<Integer> already = new HashSet<>(currentPicks);
            usable = candidates.stream()
                    .filter(b -> !already.contains(b.getNumberValue()))
                    .toList();
            if (usable.isEmpty()) return false;
        }

        List<Double> weights = new ArrayList<>(usable.size());
        for (NumberBall b : usable) {
            double base = baseWeight(b);
            double temp = WeightedPicker.applyTemperature(base, options.temperature());
            int used = usedCount.getOrDefault(b.getNumberValue(), 0);
            double eff = WeightedPicker.applyDiminishingReturns(temp, used, options.alpha());
            weights.add(eff);
        }

        int idx = WeightedPicker.pickIndexByWeight(weights, rng);
        if (idx < 0) return false;

        int value = usable.get(idx).getNumberValue();
        currentPicks.add(value);

        usedCount.put(value, usedCount.getOrDefault(value, 0) + 1);
        return true;
    }

    private double baseWeight(NumberBall b) {
        int tierCount = (b.getTierCount() == null) ? 0 : b.getTierCount();
        double base = 1.0 + tierCount;

        Tier tier = b.getTier();
        if (tier == Tier.HOT) return base * 3.0;
        if (tier == Tier.MID) return base * 1.7;
        return base * 1.0;
    }

    private List<Integer> quickPickFallbackFromBuckets(
            PoolType poolType,
            int pickCount,
            boolean allowRepeats,
            boolean ordered,
            TierBuckets buckets,
            Random rng,
            GeneratedSpecResult specOut
    ) {
        List<Integer> all = new ArrayList<>();
        buckets.hot.forEach(b -> all.add(b.getNumberValue()));
        buckets.mid.forEach(b -> all.add(b.getNumberValue()));
        buckets.cold.forEach(b -> all.add(b.getNumberValue()));

        if (all.isEmpty() || !allowRepeats && all.size() < pickCount) {
            throw new IllegalArgumentException(poolType + ": not enough eligible candidates for a full ticket");
        }

        List<Integer> picks = new ArrayList<>(pickCount);

        if (allowRepeats) {
            for (int i = 0; i < pickCount; i++) {
                picks.add(all.get(rng.nextInt(all.size())));
            }
        } else {
            Collections.shuffle(all, rng);
            picks.addAll(all.subList(0, pickCount));
        }

        finishOrder(picks, ordered, rng);
        return picks;
    }

    // -------------------------
    // Bucketing helper
    // -------------------------

    private static final class TierBuckets {
        final List<NumberBall> hot;
        final List<NumberBall> mid;
        final List<NumberBall> cold;

        TierBuckets(List<NumberBall> hot, List<NumberBall> mid, List<NumberBall> cold) {
            this.hot = hot;
            this.mid = mid;
            this.cold = cold;
        }

        List<NumberBall> all() {
            List<NumberBall> result = new ArrayList<>(hot.size() + mid.size() + cold.size());
            result.addAll(hot); result.addAll(mid); result.addAll(cold);
            return result;
        }

        static TierBuckets fromNumberBalls(List<NumberBall> balls, Set<Integer> excluded) {
            if (balls == null) return new TierBuckets(List.of(), List.of(), List.of());

            List<NumberBall> filtered = balls.stream()
                    .filter(b -> b.getNumberValue() != null)
                    .filter(b -> excluded == null || !excluded.contains(b.getNumberValue()))
                    .toList();

            Map<Tier, List<NumberBall>> byTier = filtered.stream()
                    .collect(Collectors.groupingBy(b -> b.getTier() == null ? Tier.COLD : b.getTier()));

            return new TierBuckets(
                    byTier.getOrDefault(Tier.HOT, List.of()),
                    byTier.getOrDefault(Tier.MID, List.of()),
                    byTier.getOrDefault(Tier.COLD, List.of())
            );
        }
    }

    private void finishOrder(List<Integer> picks, boolean ordered, Random random) {
        if (ordered) Collections.shuffle(picks, random);
        else Collections.sort(picks);
    }

    private int safeInt(Integer v) { return v == null ? 0 : v; }
    private boolean bool(Boolean v) { return v != null && v; }
    private int safeNullable(Integer v) { return v == null ? 0 : v; }

    private int clampPct(Integer v) {
        if (v == null) return 0;
        return Math.max(0, Math.min(100, v));
    }
}
