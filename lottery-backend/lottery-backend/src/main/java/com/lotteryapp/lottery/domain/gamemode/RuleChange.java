package com.lotteryapp.lottery.domain.gamemode;

import jakarta.persistence.*;
import lombok.*;
import java.time.*;

@Entity
@Table(name = "rule_change", indexes = @Index(name = "ix_rule_change_pending", columnList = "status,effective_date"))
@Getter @Setter
@NoArgsConstructor
public class RuleChange {
    public enum Status { PENDING, APPLIED, SUPERSEDED }
    public enum Kind { FORMAT, GAME_INFO }

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "game_mode_id", nullable = false)
    private GameMode gameMode;

    @Column(name = "effective_date", nullable = false)
    private LocalDate effectiveDate;

    @Column(nullable = false)
    private boolean official;
    @Column(nullable = false, columnDefinition = "boolean default false")
    private boolean manualStartDateOverride;
    @Column(columnDefinition = "TEXT")
    private String officialFieldsJson;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Status status = Status.PENDING;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20, columnDefinition = "varchar(20) default 'FORMAT'")
    private Kind kind = Kind.FORMAT;

    @Column(name = "definition_json", columnDefinition = "TEXT", nullable = false)
    private String definitionJson;

    @Column(name = "differences_json", columnDefinition = "TEXT", nullable = false)
    private String differencesJson;

    @Column(name = "base_format_version", nullable = false)
    private long baseFormatVersion;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "applied_at")
    private Instant appliedAt;

    @Column(name = "notification_acknowledged", nullable = false)
    private boolean notificationAcknowledged;
}
