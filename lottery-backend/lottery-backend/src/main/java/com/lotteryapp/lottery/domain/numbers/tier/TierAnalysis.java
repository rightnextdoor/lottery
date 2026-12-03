package com.lotteryapp.lottery.domain.numbers.tier;

import jakarta.persistence.*;
import lombok.*;
import java.time.*;

@Entity
@Table(name = "tier_analysis", indexes = {
        @Index(name = "ix_tier_analysis_due", columnList = "status,next_attempt_at"),
        @Index(name = "ix_tier_analysis_game", columnList = "game_mode_id")})
@Getter @Setter @NoArgsConstructor
public class TierAnalysis {
    public enum Status { QUEUED, WAITING_HISTORY, BUILDING, READY, INCOMPLETE, FAILED, STALE }
    @Id @Column(length = 64)
    private String id;
    @Column(name = "game_mode_id", nullable = false)
    private Long gameModeId;
    private long formatVersion;
    private long settingsRevision;
    private int calculationVersion;
    private long inputRevision;
    @Column(length = 64)
    private String calendarFingerprint;
    @Column(length = 40, nullable = false)
    private String drawSlot;
    @Column(nullable = false)
    private LocalDate startDate;
    private LocalDate endDate;
    private LocalDate processedThrough;
    private long processedDraws;
    private int hotPercent;
    private int midPercent;
    private Integer whiteMin;
    private Integer whiteMax;
    private int whitePickCount;
    private boolean whiteAllowRepeats;
    private Integer redMin;
    private Integer redMax;
    private int redPickCount;
    private boolean redAllowRepeats;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 24)
    private Status status;
    @Column(columnDefinition = "LONGTEXT")
    private String stateJson;
    @Column(length = 64)
    private String leaseToken;
    private Instant leaseUntil;
    @Column(name = "next_attempt_at")
    private Instant nextAttemptAt;
    @Column(length = 2000)
    private String message;
    private LocalDate dirtyFrom;
    private long generation;
}
