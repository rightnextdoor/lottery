package com.lotteryapp.lottery.dto.common;

import lombok.Builder;
import java.util.List;

@Builder
public record ListResponse<T>(List<T> items, long totalItems, int totalPages, boolean hasNext) {}
