package com.lotteryapp.lottery.domain.draw;

import java.time.LocalDate;

public record DrawIdentity(LocalDate date, String slot) {}
