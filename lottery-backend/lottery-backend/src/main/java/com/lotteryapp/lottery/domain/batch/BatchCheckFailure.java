package com.lotteryapp.lottery.domain.batch;

import jakarta.persistence.*;
import lombok.*;

@Entity @Table(name = "batch_check_failure", indexes = @Index(name = "ix_failure_batch", columnList = "saved_batch_id"))
@Getter @Setter @NoArgsConstructor
public class BatchCheckFailure {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "saved_batch_id", nullable = false)
    private SavedBatch savedBatch;
    private Long ticketId;
    @Column(nullable = false, length = 80)
    private String errorCode;
    @Column(nullable = false, length = 2000)
    private String message;
    private boolean retryable;
}
