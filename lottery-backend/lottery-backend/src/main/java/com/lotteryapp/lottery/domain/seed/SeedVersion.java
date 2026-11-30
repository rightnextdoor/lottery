package com.lotteryapp.lottery.domain.seed;

import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;

@Entity
@Table(
        name = "seed_version",
        uniqueConstraints = {
                @UniqueConstraint(name = "uk_seed_version_seed_key", columnNames = "seed_key")
        }
)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class SeedVersion {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "seed_key", nullable = false, length = 64)
    private String seedKey;

    @Column(name = "schema_version", nullable = false, precision = 6, scale = 1)
    private BigDecimal schemaVersion;
}
