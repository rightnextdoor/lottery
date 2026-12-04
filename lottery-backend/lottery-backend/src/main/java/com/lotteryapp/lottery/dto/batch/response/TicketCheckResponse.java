package com.lotteryapp.lottery.dto.batch.response;

import com.lotteryapp.lottery.domain.batch.TicketCheckStatus;
import java.util.List;
import lombok.Builder;

@Builder
public record TicketCheckResponse(List<Integer> white, List<Integer> red, TicketCheckStatus status) {}
