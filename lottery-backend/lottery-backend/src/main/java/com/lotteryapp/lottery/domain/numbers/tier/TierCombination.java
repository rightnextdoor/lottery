package com.lotteryapp.lottery.domain.numbers.tier;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "tier_combination", uniqueConstraints = @UniqueConstraint(
        name = "uk_tier_combination_counts", columnNames = {"pick_count", "hot_count", "mid_count", "cold_count"}))
@Getter
@NoArgsConstructor(access = lombok.AccessLevel.PROTECTED)
public class TierCombination {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "pick_count", nullable = false)
    private int pickCount;
    @Column(name = "hot_count", nullable = false)
    private int hotCount;
    @Column(name = "mid_count", nullable = false)
    private int midCount;
    @Column(name = "cold_count", nullable = false)
    private int coldCount;

    @PrePersist
    @PreUpdate
    void validate() {
        if (pickCount < 1 || hotCount < 0 || midCount < 0 || coldCount < 0
                || (long) hotCount + midCount + coldCount != pickCount) {
            throw new IllegalArgumentException("Invalid tier combination counts");
        }
    }
}
