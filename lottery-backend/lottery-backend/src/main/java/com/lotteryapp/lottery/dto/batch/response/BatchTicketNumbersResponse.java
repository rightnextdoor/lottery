package com.lotteryapp.lottery.dto.batch.response;

import lombok.Builder;
import java.util.List;

@Builder
public record BatchTicketNumbersResponse(List<Integer> white, List<Integer> red) {}
