package com.lotteryapp.lottery.dto.draw.response;

import com.lotteryapp.lottery.domain.draw.DrawOrigin;
import lombok.*;

import java.time.LocalDate;
import java.util.List;

@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class DrawResponse {
    private Long id;
    private Long officialSourceId;
    private java.time.Instant officialFetchedAt;
    private LocalDate drawDate;
    private DrawOrigin origin;

    private List<Integer> whiteNumbers;
    private List<Integer> redNumbers;

    private boolean hasConflict;
    private Long conflictId;
    private boolean conflictAcknowledged;
    private com.lotteryapp.lottery.domain.draw.ConflictDecision conflictDecision;
    private Long conflictRevision;
    private boolean conflictResolved;
    private boolean conflictPromptEligible;
    private boolean canUseOfficial;
    private String drawSlot;
    private java.time.LocalTime drawTimeLocal;
    private String drawTimeZoneId;
    private java.time.Instant drawAt;
    private Long jackpotAmount;
    private Long cashValue;
    private Integer multiplier;
    private long formatVersion;
}
