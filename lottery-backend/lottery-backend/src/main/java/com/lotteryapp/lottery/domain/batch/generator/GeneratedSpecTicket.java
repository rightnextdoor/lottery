package com.lotteryapp.lottery.domain.batch.generator;

import com.lotteryapp.lottery.domain.gamemode.PlayType;

public record GeneratedSpecTicket(int ticketNumber, GeneratedPicks picks, PlayType playType) {}
