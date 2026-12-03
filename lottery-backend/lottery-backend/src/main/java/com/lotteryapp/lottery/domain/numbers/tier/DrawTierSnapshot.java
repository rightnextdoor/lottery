package com.lotteryapp.lottery.domain.numbers.tier;

import jakarta.persistence.*;
import lombok.*;
import java.time.LocalDate;

@Entity
@Table(name = "draw_tier_snapshot", uniqueConstraints = {
        @UniqueConstraint(name = "uk_snapshot_analysis_date", columnNames = {"analysis_id", "draw_date"}),
        @UniqueConstraint(name = "uk_snapshot_analysis_ordinal", columnNames = {"analysis_id", "draw_ordinal"})},
        indexes = @Index(name = "ix_snapshot_analysis_date", columnList = "analysis_id,draw_date"))
@Getter @Setter @NoArgsConstructor
public class DrawTierSnapshot {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "analysis_id", nullable = false, length = 64)
    private String analysisId;
    private Long drawResultId;
    @Column(name = "draw_date", nullable = false)
    private LocalDate drawDate;
    @Column(name = "draw_ordinal", nullable = false)
    private long drawOrdinal;
    private Long mainCombinationId;
    private Long bonusCombinationId;
    @Column(columnDefinition = "TEXT", nullable = false)
    private String winningTiersJson;
    @Column(columnDefinition = "LONGTEXT")
    private String checkpointJson;
}
