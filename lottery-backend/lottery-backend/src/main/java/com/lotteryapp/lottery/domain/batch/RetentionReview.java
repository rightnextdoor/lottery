package com.lotteryapp.lottery.domain.batch;

import jakarta.persistence.*;
import lombok.*;
import java.time.Instant;

@Entity
@Table(name = "retention_review")
@Getter @Setter @NoArgsConstructor
public class RetentionReview {
    @Id @Column(length = 36)
    private String id;
    @Column(nullable = false)
    private Instant createdAt;
    private Instant openedAt;
    private String timeZoneId;
}
