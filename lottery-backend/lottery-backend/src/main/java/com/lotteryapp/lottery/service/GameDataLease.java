package com.lotteryapp.lottery.service;

import com.lotteryapp.lottery.domain.gamemode.GameMode;
import java.time.Instant;
import java.util.Objects;

public final class GameDataLease {
    private GameDataLease() {}

    public static boolean busy(GameMode mode) {
        return mode.getDataLeaseToken() != null && mode.getDataLeaseUntil() != null
                && mode.getDataLeaseUntil().isAfter(Instant.now());
    }

    public static boolean acquire(GameMode mode, String token) {
        if (busy(mode) && !Objects.equals(mode.getDataLeaseToken(), token)) return false;
        mode.setDataLeaseToken(token); mode.setDataLeaseUntil(Instant.now().plusSeconds(120));
        return true;
    }

    public static void renew(GameMode mode, String token) {
        if (!Objects.equals(mode.getDataLeaseToken(), token)) throw new HistoryImportLeaseLostException();
        mode.setDataLeaseUntil(Instant.now().plusSeconds(120));
    }

    public static void release(GameMode mode, String token) {
        if (Objects.equals(mode.getDataLeaseToken(), token)) {
            mode.setDataLeaseToken(null); mode.setDataLeaseUntil(null);
        }
    }
}
