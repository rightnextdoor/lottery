package com.lotteryapp.lottery.dto.rules.request;

import com.lotteryapp.lottery.domain.gamemode.PlayType;
import java.util.Set;
import com.lotteryapp.lottery.domain.gamemode.WinningCondition;
import java.util.List;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Min;
import lombok.*;

import java.time.LocalDate;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UpdateRulesRequest {

    @NotNull
    private Long gameModeId;

    private LocalDate formatStartDate;

    @Min(0)
    private Integer whiteMin;

    @Min(0)
    private Integer whiteMax;

    @Min(1)
    private Integer whitePickCount;

    private Boolean whiteOrdered;
    private Boolean whiteAllowRepeats;

    @Min(0)
    private Integer redMin;

    @Min(0)
    private Integer redMax;

    @Min(0)
    private Integer redPickCount;

    private Boolean redOrdered;
    private Boolean redAllowRepeats;
    private Set<PlayType> supportedPlayTypes;
    private List<WinningCondition> winningConditions;

    private Boolean confirmHistoryDeletion;
    private String confirmationToken;
}
