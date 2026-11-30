package com.lotteryapp.lottery.seed.model;

import lombok.*;

import java.math.BigDecimal;
import java.util.List;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class StatesSeedFile {

    private BigDecimal schemaVersion;
    private List<JurisdictionSeed> jurisdictions;

    @Getter
    @Setter
    @NoArgsConstructor
    @AllArgsConstructor
    public static class JurisdictionSeed {
        private String code;
        private String name;
        private Boolean enabled;
    }
}
