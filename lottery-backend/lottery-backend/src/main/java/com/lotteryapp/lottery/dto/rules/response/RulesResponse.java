package com.lotteryapp.lottery.dto.rules.response;

import com.lotteryapp.lottery.domain.gamemode.PlayType;
import java.util.Set;
import com.lotteryapp.lottery.domain.gamemode.WinningCondition;
import java.util.List;

import lombok.*;

import java.time.LocalDate;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RulesResponse {

    private Long id;
    private Long gameModeId;

    private LocalDate formatStartDate;
    private Long formatStartDateSourceId;
    private java.util.Map<String, Object> formatStartDateEvidence;

    private Integer whiteMin;
    private Integer whiteMax;
    private Integer whitePickCount;
    private Boolean whiteOrdered;
    private Boolean whiteAllowRepeats;

    private Integer redMin;
    private Integer redMax;
    private Integer redPickCount;
    private Boolean redOrdered;
    private Boolean redAllowRepeats;
    private Set<PlayType> supportedPlayTypes;
    private List<WinningCondition> winningConditions;

    private long formatVersion;
    private boolean winningConditionsAvailable;
    private String origin;
    private Set<String> manualFields;
    private List<com.lotteryapp.lottery.dto.gamemode.response.GameFieldConflictResponse> fieldConflicts;
}
