package com.lotteryapp.lottery.dto.tier.response;

import java.util.List;

public record TierHistoryResponse(TierAnalysisStatusResponse analysis, List<DrawTierSnapshotResponse> draws,
                                  int pageNumber, int pageSize, long totalElements, int totalPages) {}
