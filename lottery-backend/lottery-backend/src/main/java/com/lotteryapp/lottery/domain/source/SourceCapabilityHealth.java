package com.lotteryapp.lottery.domain.source;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "source_capability_health", uniqueConstraints =
        @UniqueConstraint(name = "uk_source_capability_health", columnNames = {"source_id", "capability"}))
@Getter
@Setter
@NoArgsConstructor
public class SourceCapabilityHealth {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "source_id", nullable = false)
    private Source source;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private SourceCapability capability;

    @Column(nullable = false)
    private int consecutiveFailures;

    @Column(nullable = false)
    private boolean needsAttention;

    private Instant lastAttemptAt;
    private Instant lastSuccessAt;

    @Column(length = 1000)
    private String lastFailureReason;
}
