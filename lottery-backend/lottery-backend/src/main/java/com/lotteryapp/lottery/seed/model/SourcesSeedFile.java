package com.lotteryapp.lottery.seed.model;

import lombok.*;

import java.math.BigDecimal;
import java.util.List;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class SourcesSeedFile {

    private BigDecimal schemaVersion;
    private List<SourceSeed> sources;

    @Getter
    @Setter
    @NoArgsConstructor
    @AllArgsConstructor
    public static class SourceSeed {

        private String sourceKey;
        private String endpointKey;

        private String stateCode;
        private String modeKey;
        private Integer priority;
        private Boolean enabled;

        private String sourceType;
        private String parserKey;
        private String urlTemplate;

        private Boolean supportsGameList;
        private Boolean supportsDrawLatest;
        private Boolean supportsDrawByDate;
        private Boolean supportsDrawHistory;
        private Boolean supportsRules;
        private Boolean supportsSchedule;
        private Boolean supportsJackpotAmount;
        private Boolean supportsCashValue;
        private Boolean supportsDrawTime;
        private Boolean supportsTimeZone;
    }
}
