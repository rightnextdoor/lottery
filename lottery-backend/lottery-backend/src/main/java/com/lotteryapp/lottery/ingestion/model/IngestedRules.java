package com.lotteryapp.lottery.ingestion.model;

import com.lotteryapp.lottery.domain.gamemode.PlayType;
import java.util.Set;
import com.lotteryapp.lottery.domain.gamemode.WinningCondition;
import java.util.List;

import lombok.*;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;

@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class IngestedRules {

    private Long gameModeId;
    private String stateCode;

    private Long sourceId;
    private Instant fetchedAt;
    private Map<String, Object> meta;

    private LocalDate formatStartDate;

    private Integer whitePickCount;
    private Integer whiteMin;
    private Integer whiteMax;
    private Boolean whiteOrdered;
    private Boolean whiteAllowRepeats;

    private Integer redPickCount;
    private Integer redMin;
    private Integer redMax;
    private Boolean redOrdered;
    private Boolean redAllowRepeats;
    private Set<PlayType> supportedPlayTypes;
    private List<WinningCondition> winningConditions;

    private Boolean confirmedFormatChange;
}
