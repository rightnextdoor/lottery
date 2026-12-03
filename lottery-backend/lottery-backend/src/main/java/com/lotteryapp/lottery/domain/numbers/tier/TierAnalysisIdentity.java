package com.lotteryapp.lottery.domain.numbers.tier;

import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.LocalDate;
import java.util.HexFormat;

public final class TierAnalysisIdentity {
    private TierAnalysisIdentity() {}

    public static String key(Long gameId, long format, String slot, LocalDate start, long settings, int calculation) {
        String input = gameId + "|" + format + "|" + slot + "|" + start + "|" + settings + "|" + calculation;
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException(error);
        }
    }
}
