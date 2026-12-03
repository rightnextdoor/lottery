package com.lotteryapp.lottery.dto.ticketgen.response;

import com.lotteryapp.lottery.domain.gamemode.PlayType;

public record GeneratedTicketResponse(int ticketNumber, GeneratedPicksResponse picks, PlayType playType) {}
