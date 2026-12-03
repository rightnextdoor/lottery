package com.lotteryapp.lottery.dto.generatorspec.response;

import lombok.*;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class GeneratorSpecResponse {

    private Long id;
    private Long gameModeId;

    private int ticketCount;

    private Long whiteGroupId;
    private Long redGroupId;
    private Long mainCombinationId;
    private Long bonusCombinationId;
    private java.util.Map<com.lotteryapp.lottery.domain.gamemode.PlayType, Integer> playTypeCounts;

    private boolean excludeLastDrawNumbers;
}
