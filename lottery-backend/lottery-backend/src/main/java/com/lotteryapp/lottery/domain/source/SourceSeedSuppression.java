package com.lotteryapp.lottery.domain.source;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "source_seed_suppression")
@Getter
@NoArgsConstructor
public class SourceSeedSuppression {
    @Id
    @Column(name = "endpoint_key", length = 160)
    private String endpointKey;

    public SourceSeedSuppression(String _endpointKey) {
        endpointKey = _endpointKey;
    }
}
