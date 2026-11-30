package com.lotteryapp.lottery.domain.gamemode;

import com.lotteryapp.common.exception.BadRequestException;
import com.lotteryapp.lottery.ingestion.model.IngestedRules;
import java.time.LocalDate;
import java.util.*;

public record RulesDefinition(
        LocalDate formatStartDate,
        Integer whiteMin, Integer whiteMax, Integer whitePickCount,
        Boolean whiteOrdered, Boolean whiteAllowRepeats,
        Integer redMin, Integer redMax, Integer redPickCount,
        Boolean redOrdered, Boolean redAllowRepeats,
        Set<PlayType> supportedPlayTypes, List<WinningCondition> winningConditions
) {
    public static RulesDefinition from(Rules _rules) {
        return new RulesDefinition(_rules.getFormatStartDate(),
                _rules.getWhiteMin(), _rules.getWhiteMax(), _rules.getWhitePickCount(),
                _rules.getWhiteOrdered(), _rules.getWhiteAllowRepeats(),
                _rules.getRedMin(), _rules.getRedMax(), _rules.getRedPickCount(),
                _rules.getRedOrdered(), _rules.getRedAllowRepeats(),
                new LinkedHashSet<>(_rules.getSupportedPlayTypes()),
                _rules.getWinningConditions().stream()
                        .map(c -> new WinningCondition(c.getPlayType(), c.getWhiteMatches(), c.getRedMatches()))
                        .toList());
    }

    public static RulesDefinition merge(IngestedRules _update, RulesDefinition _current) {
        return new RulesDefinition(
                value(_update.getFormatStartDate(), _current == null ? null : _current.formatStartDate()),
                value(_update.getWhiteMin(), _current == null ? null : _current.whiteMin()),
                value(_update.getWhiteMax(), _current == null ? null : _current.whiteMax()),
                value(_update.getWhitePickCount(), _current == null ? null : _current.whitePickCount()),
                value(_update.getWhiteOrdered(), _current == null ? false : _current.whiteOrdered()),
                value(_update.getWhiteAllowRepeats(), _current == null ? false : _current.whiteAllowRepeats()),
                value(_update.getRedMin(), _current == null ? null : _current.redMin()),
                value(_update.getRedMax(), _current == null ? null : _current.redMax()),
                value(_update.getRedPickCount(), _current == null ? 0 : _current.redPickCount()),
                value(_update.getRedOrdered(), _current == null ? false : _current.redOrdered()),
                value(_update.getRedAllowRepeats(), _current == null ? false : _current.redAllowRepeats()),
                value(_update.getSupportedPlayTypes(), _current == null ? Set.of() : _current.supportedPlayTypes()),
                value(_update.getWinningConditions(), _current == null ? List.of() : _current.winningConditions()));
    }

    public RulesDefinition validated() {
        validatePool("Main", whiteMin, whiteMax, whitePickCount, whiteAllowRepeats, false);
        validatePool("Bonus", redMin, redMax, redPickCount, redAllowRepeats, true);
        Set<PlayType> types = supportedPlayTypes == null ? new LinkedHashSet<>()
                : new LinkedHashSet<>(supportedPlayTypes);
        if (types.contains(null)) throw new BadRequestException("Play types cannot contain null");
        if (types.isEmpty()) {
            types.add(Boolean.TRUE.equals(whiteOrdered) ? PlayType.STRAIGHT : PlayType.STANDARD);
        }
        if (!Boolean.TRUE.equals(whiteOrdered)
                && (types.contains(PlayType.STRAIGHT) || types.contains(PlayType.BOX))) {
            throw new BadRequestException("Straight and Box require an ordered main pool");
        }
        List<WinningCondition> conditions = winningConditions == null ? List.of() : winningConditions;
        Set<String> distinct = new HashSet<>();
        for (WinningCondition condition : conditions) {
            if (condition == null || !types.contains(condition.getPlayType())
                    || condition.getWhiteMatches() < 0 || condition.getWhiteMatches() > whitePickCount
                    || condition.getRedMatches() < 0
                    || condition.getRedMatches() > (redPickCount == null ? 0 : redPickCount)) {
                throw new BadRequestException("Winning conditions must use supported play types and valid match counts");
            }
            String key = condition.getPlayType() + ":" + condition.getWhiteMatches() + ":" + condition.getRedMatches();
            if (!distinct.add(key)) throw new BadRequestException("Duplicate winning condition");
        }
        int bonusCount = redPickCount == null ? 0 : redPickCount;
        return new RulesDefinition(formatStartDate, whiteMin, whiteMax, whitePickCount,
                Boolean.TRUE.equals(whiteOrdered), Boolean.TRUE.equals(whiteAllowRepeats),
                bonusCount == 0 ? null : redMin, bonusCount == 0 ? null : redMax, bonusCount,
                bonusCount > 0 && Boolean.TRUE.equals(redOrdered),
                bonusCount > 0 && Boolean.TRUE.equals(redAllowRepeats), types, conditions);
    }

    public void applyTo(Rules _rules) {
        _rules.setFormatStartDate(formatStartDate);
        _rules.setWhiteMin(whiteMin);
        _rules.setWhiteMax(whiteMax);
        _rules.setWhitePickCount(whitePickCount);
        _rules.setWhiteOrdered(whiteOrdered);
        _rules.setWhiteAllowRepeats(whiteAllowRepeats);
        _rules.setRedMin(redMin);
        _rules.setRedMax(redMax);
        _rules.setRedPickCount(redPickCount);
        _rules.setRedOrdered(redOrdered);
        _rules.setRedAllowRepeats(redAllowRepeats);
        _rules.getSupportedPlayTypes().clear();
        _rules.getSupportedPlayTypes().addAll(supportedPlayTypes);
        _rules.getWinningConditions().clear();
        for (WinningCondition condition : winningConditions) {
            _rules.getWinningConditions().add(new WinningCondition(
                    condition.getPlayType(), condition.getWhiteMatches(), condition.getRedMatches()));
        }
    }

    public Map<String, Object> snapshot() {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("formatStartDate", formatStartDate);
        fields.put("whiteMin", whiteMin);
        fields.put("whiteMax", whiteMax);
        fields.put("whitePickCount", whitePickCount);
        fields.put("whiteOrdered", whiteOrdered);
        fields.put("whiteAllowRepeats", whiteAllowRepeats);
        fields.put("redMin", redMin);
        fields.put("redMax", redMax);
        fields.put("redPickCount", redPickCount);
        fields.put("redOrdered", redOrdered);
        fields.put("redAllowRepeats", redAllowRepeats);
        fields.put("supportedPlayTypes", new TreeSet<>(supportedPlayTypes));
        fields.put("winningConditions", winningConditions.stream()
                .map(c -> c.getPlayType() + ":" + c.getWhiteMatches() + ":" + c.getRedMatches())
                .sorted().toList());
        return fields;
    }

    public Map<String, Object> differences(RulesDefinition _before) {
        Map<String, Object> old = _before == null ? Map.of() : _before.snapshot();
        Map<String, Object> changes = new LinkedHashMap<>();
        snapshot().forEach((field, next) -> {
            if (!Objects.equals(old.get(field), next)) {
                Map<String, Object> difference = new LinkedHashMap<>();
                difference.put("old", old.get(field));
                difference.put("new", next);
                changes.put(field, difference);
            }
        });
        return changes;
    }

    private static void validatePool(String _label, Integer _min, Integer _max,
                                     Integer _count, Boolean _repeats, boolean _optional) {
        int count = _count == null ? 0 : _count;
        if (_optional && count == 0) return;
        if (count < 1 || _min == null || _max == null || _min < 0 || _max < _min) {
            throw new BadRequestException(_label + " pool requires a valid range and positive pick count");
        }
        if (!Boolean.TRUE.equals(_repeats) && count > (long) _max - _min + 1) {
            throw new BadRequestException(_label + " pick count exceeds the available numbers without repeats");
        }
    }

    private static <T> T value(T _next, T _current) {
        return _next == null ? _current : _next;
    }
}
