package com.lotteryapp.lottery.domain.numbers.tier;

import com.lotteryapp.lottery.domain.numbers.PoolType;
import jakarta.persistence.*;
import lombok.*;

@Entity
@Table(name = "tier_combination_stats", uniqueConstraints = @UniqueConstraint(
        name = "uk_tier_stats_analysis_pool_combo", columnNames = {"analysis_id", "pool_type", "combination_id"}))
@Getter @Setter @NoArgsConstructor
public class TierCombinationStats {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "analysis_id", nullable = false, length = 64)
    private String analysisId;
    @Enumerated(EnumType.STRING) @Column(name = "pool_type", nullable = false, length = 10)
    private PoolType poolType;
    @Column(name = "combination_id", nullable = false)
    private Long combinationId;
    @Column(nullable = false)
    private long occurrences;
}
