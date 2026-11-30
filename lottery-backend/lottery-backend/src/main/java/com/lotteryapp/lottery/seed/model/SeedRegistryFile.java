package com.lotteryapp.lottery.seed.model;

import lombok.*;

import java.math.BigDecimal;
import java.util.List;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class SeedRegistryFile {

    private BigDecimal schemaVersion;
    private List<SeedRegistryEntry> seeds;

    @Getter
    @Setter
    @NoArgsConstructor
    @AllArgsConstructor
    public static class SeedRegistryEntry {
        private String seedKey;
        private String path;
    }
}
