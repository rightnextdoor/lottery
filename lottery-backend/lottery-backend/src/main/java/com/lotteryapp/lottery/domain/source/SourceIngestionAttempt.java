package com.lotteryapp.lottery.domain.source;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "source_ingestion_attempt", indexes = @Index(name = "ix_source_attempt", columnList = "source_id,created_at"))
@Getter @Setter @NoArgsConstructor
public class SourceIngestionAttempt {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @Column(name = "source_id", nullable = false) private Long sourceId;
    @Column(name = "created_at", nullable = false) private Instant createdAt;
    @Column(columnDefinition = "TEXT", nullable = false) private String reportJson;
}
