package com.lotteryapp.lottery.domain.batch.generator;

import com.lotteryapp.lottery.domain.gamemode.Rules;
import com.lotteryapp.lottery.domain.numbers.NumberBall;
import java.util.*;

public record GeneratorContext(Rules rules, List<NumberBall> whiteBalls, List<NumberBall> redBalls,
        boolean favorFrequentlyDrawnNumbers, boolean excludeLastDrawNumbers,
        Set<Integer> excludedWhiteNumbers, Set<Integer> excludedRedNumbers) {
    public GeneratorContext {
        Objects.requireNonNull(rules, "rules");
        if (excludedWhiteNumbers == null) excludedWhiteNumbers = Set.of();
        if (excludedRedNumbers == null) excludedRedNumbers = Set.of();
    }
}
