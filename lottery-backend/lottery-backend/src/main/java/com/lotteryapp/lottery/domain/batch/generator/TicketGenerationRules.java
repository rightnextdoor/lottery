package com.lotteryapp.lottery.domain.batch.generator;

import com.lotteryapp.lottery.domain.gamemode.*;
import java.util.*;

public final class TicketGenerationRules {
    private TicketGenerationRules() {}

    public static void validate(Rules rules) {
        definition(rules).validated();
        bounds(rules.getWhiteMin(), rules.getWhiteMax(), rules.getWhitePickCount());
        if (rules.getRedPickCount() != null && rules.getRedPickCount() > 0)
            bounds(rules.getRedMin(), rules.getRedMax(), rules.getRedPickCount());
    }

    public static RulesDefinition definition(Rules rules) {
        if (rules == null || rules.getWhiteOrdered() == null || rules.getWhiteAllowRepeats() == null
                || rules.getRedPickCount() == null || rules.getRedPickCount() < 0
                || rules.getRedPickCount() > 0 && (rules.getRedOrdered() == null || rules.getRedAllowRepeats() == null))
            throw new IllegalArgumentException("Pool counts, ordering, and repeat behavior must be configured");
        return new RulesDefinition(rules.getFormatStartDate(), rules.getWhiteMin(), rules.getWhiteMax(), rules.getWhitePickCount(),
                rules.getWhiteOrdered(), rules.getWhiteAllowRepeats(), rules.getRedMin(), rules.getRedMax(), rules.getRedPickCount(),
                rules.getRedOrdered(), rules.getRedAllowRepeats(), rules.getSupportedPlayTypes(), List.of());
    }

    private static void bounds(int min, int max, int count) {
        if ((long) max - min + 1 > 2000 || count > 100)
            throw new IllegalArgumentException("Generation supports pools up to 2000 values and up to 100 picks");
    }

    public static void validatePicks(Rules rules, List<Integer> white, List<Integer> red) {
        validatePool(white, rules.getWhiteMin(), rules.getWhiteMax(), rules.getWhitePickCount(),
                Boolean.TRUE.equals(rules.getWhiteAllowRepeats()), "Main");
        int count = rules.getRedPickCount() == null ? 0 : rules.getRedPickCount();
        validatePool(red, rules.getRedMin(), rules.getRedMax(), count,
                Boolean.TRUE.equals(rules.getRedAllowRepeats()), "Bonus");
    }

    private static void validatePool(List<Integer> values, Integer min, Integer max, int count, boolean repeats, String label) {
        var picks = values == null ? List.<Integer>of() : values;
        if (picks.size() != count) throw new IllegalArgumentException(label + " pool requires exactly " + count + " picks");
        for (var value : picks) if (value == null || value < min || value > max)
            throw new IllegalArgumentException(label + " pick is outside the active rules");
        if (!repeats && new HashSet<>(picks).size() != picks.size())
            throw new IllegalArgumentException(label + " pool does not allow repeated numbers");
    }

    public static Set<PlayType> supported(Rules rules) {
        return definition(rules).validated().supportedPlayTypes();
    }

    public static Map<PlayType, Integer> allocations(Rules rules, int tickets, Map<PlayType, Integer> requested) {
        Set<PlayType> supported = supported(rules);
        Map<PlayType, Integer> counts = new EnumMap<>(PlayType.class);
        if (requested != null) for (var entry : requested.entrySet()) {
            if (entry.getKey() == null || !supported.contains(entry.getKey()))
                throw new IllegalArgumentException("Play type is not supported by this game: " + entry.getKey());
            if (entry.getValue() == null) continue;
            if (entry.getValue() < 0 || entry.getValue() > tickets)
                throw new IllegalArgumentException("Play-type counts must be between zero and ticketCount");
            counts.put(entry.getKey(), entry.getValue());
        }
        long sum = counts.values().stream().mapToLong(Integer::longValue).sum();
        if (sum > tickets || sum < tickets && counts.keySet().containsAll(supported))
            throw new IllegalArgumentException("Play-type counts must allocate exactly ticketCount tickets");
        return counts;
    }

    public static List<PlayType> playTypes(Rules rules, int tickets, Map<PlayType, Integer> requested, Random random) {
        var counts = allocations(rules, tickets, requested);
        var supported = new ArrayList<>(supported(rules));
        supported.sort(Comparator.naturalOrder());
        List<PlayType> result = new ArrayList<>(tickets);
        counts.forEach((type, count) -> { for (int i = 0; i < count; i++) result.add(type); });
        var remaining = supported.stream().filter(type -> !counts.containsKey(type)).toList();
        while (result.size() < tickets) result.add(remaining.get(random.nextInt(remaining.size())));
        Collections.shuffle(result, random);
        return result;
    }

    public static PlayType savedPlayType(Rules rules, PlayType type) {
        var supported = supported(rules);
        if (type == null) {
            if (supported.size() != 1) throw new IllegalArgumentException("playType is required when saving tickets for this game");
            return supported.iterator().next();
        }
        if (!supported.contains(type)) throw new IllegalArgumentException("Unsupported saved ticket playType: " + type);
        return type;
    }
}
