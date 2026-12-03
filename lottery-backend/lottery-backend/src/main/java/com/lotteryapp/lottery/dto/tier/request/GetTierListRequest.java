package com.lotteryapp.lottery.dto.tier.request;


import com.lotteryapp.lottery.domain.numbers.PoolType;
import com.lotteryapp.lottery.domain.numbers.Tier;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@lombok.EqualsAndHashCode(callSuper = true)
public class GetTierListRequest extends TierAnalysisRequest {
    private PoolType poolType;
    private Tier tier;
}
