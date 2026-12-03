package com.lotteryapp.lottery.dto.generatorspec.request;

import lombok.*;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class CreateGeneratorSpecRequest {

    private Long gameModeId;

    private int ticketCount;

    private Long whiteGroupId; // nullable
    private Long redGroupId;   // nullable
    private Long mainCombinationId;
    private Long bonusCombinationId;
    private java.util.Map<com.lotteryapp.lottery.domain.gamemode.PlayType, Integer> playTypeCounts;

    private boolean excludeLastDrawNumbers;
}
