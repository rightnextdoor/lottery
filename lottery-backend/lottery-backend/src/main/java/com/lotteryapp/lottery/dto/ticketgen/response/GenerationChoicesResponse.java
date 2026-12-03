package com.lotteryapp.lottery.dto.ticketgen.response;

import com.lotteryapp.lottery.dto.ticketgen.request.GenerateBatchRequest;
import java.time.LocalDate;
import java.util.List;

public record GenerationChoicesResponse(Long gameModeId, long formatVersion, long revision,
        boolean saved, boolean valid, LocalDate defaultStartDate, GenerateBatchRequest choices, List<String> warnings) {}
