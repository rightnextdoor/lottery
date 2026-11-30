package com.lotteryapp.lottery.seed.model;

import com.lotteryapp.lottery.dto.gamemode.DrawTimeSlotDto;
import java.util.Set;
import com.lotteryapp.lottery.domain.gamemode.PlayType;
import com.lotteryapp.lottery.domain.gamemode.WinningCondition;

import lombok.*;

import java.math.BigDecimal;
import java.util.List;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class GameModesSeedFile {

    private BigDecimal schemaVersion;

    // Multi-state games (direct list of modes)
    private List<GameModeSeed> gameModes;

    // State-only games grouped by jurisdictionCode
    private List<StateBlockSeed> states;

    @Getter
    @Setter
    @NoArgsConstructor
    @AllArgsConstructor
    public static class StateBlockSeed {
        private String jurisdictionCode;
        private List<GameModeSeed> stateOnlyGames;
    }

    @Getter
    @Setter
    @NoArgsConstructor
    @AllArgsConstructor
    public static class GameModeSeed {
        private String modeKey;
        private String displayName;
        private String scope;
        private String jurisdictionCode;
        private List<String> drawDays;
        private List<DrawTimeSlotDto> drawTimeSlots;
        private Set<String> availableStateCodes;
        private RulesSeed rules;
    }

    @Getter
    @Setter
    @NoArgsConstructor
    @AllArgsConstructor
    public static class RulesSeed {
        private String formatStartDate;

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
    }
}
