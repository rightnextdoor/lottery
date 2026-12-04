package com.lotteryapp.lottery.domain.batch;

import jakarta.persistence.*;
import lombok.*;
import java.time.Instant;

@Entity
@Table(name = "retention_review_entry", indexes = {
    @Index(name = "ix_retention_review_entries", columnList = "review_id,created_at,batch_id"),
    @Index(name = "ix_retention_queue", columnList = "queued,next_attempt_at"),
    @Index(name = "ix_retention_deadline", columnList = "deletion_deadline")
})
@Getter @Setter @NoArgsConstructor
public class RetentionReviewEntry {
    @Id
    private Long batchId;
    @Column(length = 36)
    private String reviewId;
    @Column(nullable = false)
    private String batchName;
    @Column(nullable = false)
    private Instant createdAt;
    private long retentionRevision;
    private Instant expiresAt;
    private Instant deletionDeadline;
    private boolean queued;
    private Instant nextAttemptAt;
    private int attempts;
    private String requestedAction;
    @Column(length = 2000)
    private String errorMessage;
    private boolean retryable;
}
