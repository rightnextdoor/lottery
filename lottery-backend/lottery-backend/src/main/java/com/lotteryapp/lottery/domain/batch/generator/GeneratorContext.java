package com.lotteryapp.lottery.domain.batch.generator;

import com.lotteryapp.lottery.domain.gamemode.Rules;
import com.lotteryapp.lottery.domain.numbers.NumberBall;

import java.util.List;

public record GeneratorContext(
        Rules rules,
        List<NumberBall> whiteBalls,
        List<NumberBall> redBalls,
        GeneratorOptions options,
        List<NumberBall> analyzedWhiteBalls,
        List<NumberBall> analyzedRedBalls
) {
    public GeneratorContext {
        if (rules == null) throw new IllegalArgumentException("rules is required");
        if (options == null) options = GeneratorOptions.defaults();
    }

    public GeneratorContext(Rules rules, List<NumberBall> white, List<NumberBall> red, GeneratorOptions options) {
        this(rules, white, red, options, null, null);
    }
}
