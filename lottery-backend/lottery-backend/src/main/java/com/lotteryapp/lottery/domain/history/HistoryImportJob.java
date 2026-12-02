package com.lotteryapp.lottery.domain.history;

import jakarta.persistence.*;
import lombok.*;
import java.time.*;

@Entity @Getter @Setter @NoArgsConstructor
@Table(name = "history_import_job")
public class HistoryImportJob {
    @Id
    private Long gameModeId;
    private long formatVersion;
    private long generation;
    private LocalDate rangeStart;
    private LocalDate rangeEnd;
    private LocalDate workStart;
    @Column(length = 64)
    private String calendarFingerprint;
    @Enumerated(EnumType.STRING) @Column(length = 30, nullable = false)
    private HistoryImportStatus status = HistoryImportStatus.WAITING_FOR_SETUP;
    private Instant createdAt = Instant.now();
    private Instant updatedAt = Instant.now();
    private Instant lastAttemptAt;
    private Instant completedAt;
    private Instant retryAt;
    private Instant leaseUntil;
    private String leaseToken;
    private int attempts;
    private long insertedDraws;
    private long processedDraws;
    private long availableDraws;
    private long expectedDraws;
    private long missingDraws;
    private boolean derivedStateDirty;
    @Column(length = 60)
    private String reason;
    @Column(length = 2000)
    private String message;
    @Column(columnDefinition = "TEXT")
    private String detailsJson;
    public HistoryImportJob(Long id) { gameModeId = id; }
}

