package com.lotteryapp.lottery.domain.batch;

import com.lotteryapp.lottery.domain.gamemode.GameMode;
import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "saved_batch", indexes = @Index(name = "ix_batch_retention", columnList = "keep_forever,expires_at,created_at,id"))
@Getter @Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class SavedBatch {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(optional = false, fetch = FetchType.LAZY)
    @JoinColumn(name = "game_mode_id", nullable = false)
    private GameMode gameMode;

    @Column(nullable = false, length = 120)
    private String name;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "keep_forever", nullable = false)
    @Builder.Default
    private Boolean keepForever = false;

    @Column(name = "expires_at")
    private Instant expiresAt;

    @Column(nullable = false, columnDefinition = "bigint default 0")
    private long retentionRevision;

    public void advanceRetentionRevision() { retentionRevision = Math.incrementExact(retentionRevision); }

    @Column(name = "checked", nullable = false)
    @Builder.Default
    private Boolean checked = false;

    @Column(name = "invalid_rules_changed", nullable = false, columnDefinition = "boolean default false")
    @Builder.Default
    private boolean invalidRulesChanged = false;

    @Column(nullable = false, columnDefinition = "boolean default false")
    @Builder.Default
    private boolean gameRemoved = false;
    @Column(nullable = false, columnDefinition = "boolean default false")
    @Builder.Default
    private boolean mergeConflict = false;
    @Column(length = 2000)
    private String invalidReason;
    private String drawSlot;
    @Column(columnDefinition = "TEXT")
    private String originalRulesJson;

    @OneToMany(mappedBy = "savedBatch", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("specNumber ASC, ticketNumber ASC")
    @Builder.Default
    private List<Ticket> tickets = new ArrayList<>();

    @OneToMany(mappedBy = "savedBatch", cascade = CascadeType.ALL, orphanRemoval = true)
    @Builder.Default
    private List<BatchCheckFailure> failures = new ArrayList<>();

    private Instant lastActivityAt;
    private java.time.LocalDate assignedDrawDate;
    private Instant assignedDrawAt;
    private String assignedDrawTimeZoneId;
    private Long assignedFormatVersion;
    @Builder.Default
    private Boolean notificationSeen = false;
    @Column(columnDefinition = "boolean default false", nullable = false)
    private boolean assignmentInitialized;
    @Column(length = 2000)
    private String assignmentError;
    @Enumerated(EnumType.STRING)
    private BatchStatus checkStatus;

    public boolean hasAssignedAttempt() {
        return checkStatus == BatchStatus.CHECKED || checkStatus == BatchStatus.PARTIALLY_CHECKED || checkStatus == BatchStatus.CHECK_FAILED;
    }

    @Transient
    public BatchStatus getStatus() {
        if (gameRemoved) return BatchStatus.GAME_REMOVED;
        if (mergeConflict) return BatchStatus.MERGE_CONFLICT;
        if (invalidRulesChanged) return BatchStatus.INVALID_RULES_CHANGED;
        return checkStatus == null ? BatchStatus.ASSIGNMENT_UNAVAILABLE : checkStatus;
    }

    @PrePersist
    void prePersist() {
        Instant now = Instant.now();

        if (createdAt == null) createdAt = now;
        if (lastActivityAt == null) lastActivityAt = createdAt;
        if (keepForever == null) keepForever = false;
        if (checked == null) checked = false;

        if (Boolean.TRUE.equals(keepForever)) {
            expiresAt = null;
            return;
        }

        if (expiresAt == null) {
            // Retention review is independent of the check status.
            expiresAt = OffsetDateTime.ofInstant(createdAt, ZoneOffset.UTC)
                    .plusMonths(12)
                    .toInstant();
        }
    }
}
