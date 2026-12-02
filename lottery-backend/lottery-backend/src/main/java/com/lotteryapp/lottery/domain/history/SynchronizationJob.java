package com.lotteryapp.lottery.domain.history;

import com.lotteryapp.lottery.domain.source.SourceCapability;
import jakarta.persistence.*;
import lombok.*;
import java.time.*;

@Entity @Getter @Setter @NoArgsConstructor
@Table(name = "synchronization_job", indexes = {
        @Index(name = "ix_sync_game", columnList = "game_mode_id"),
        @Index(name = "ix_sync_due", columnList = "status,next_attempt_at,lease_until")})
public class SynchronizationJob {
    public enum Kind { PUBLICATION, RECHECK }
    public enum Status { WAITING, RUNNING, WAITING_PUBLICATION, COMPLETE, INCOMPLETE, EXPIRED, CANCELLED }
    @Id @Column(length = 64)
    private String id;
    private Long gameModeId;
    private long formatVersion;
    @Enumerated(EnumType.STRING) @Column(length = 20)
    private Kind kind;
    @Enumerated(EnumType.STRING) @Column(length = 30)
    private Status status;
    @Enumerated(EnumType.STRING) @Column(length = 30)
    private SourceCapability capability;
    private String drawSlot;
    private LocalDate startDate;
    private LocalDate endDate;
    private LocalDate requestedStartDate;
    private LocalDate requestedEndDate;
    private Instant drawAt;
    private Instant deadline;
    private Instant nextAttemptAt;
    private Instant lastAttemptAt;
    private Instant completedAt;
    private Instant leaseUntil;
    private String leaseToken;
    private int attempts;
    private boolean manualAttempt;
    private long added;
    private long corrected;
    private long unchanged;
    private long conflicted;
    private long failed;
    private long unresolved;
    private boolean derivedStateDirty;
    @Column(length = 2000)
    private String message;
    @Column(columnDefinition = "MEDIUMTEXT")
    private String detailsJson;
}
