package com.lotteryapp.lottery.domain.numbers.tier;

import com.lotteryapp.lottery.domain.gamemode.GameMode;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "tier_assignment_settings")
@Getter
@NoArgsConstructor(access = lombok.AccessLevel.PROTECTED)
public class TierAssignmentSettings {
    @Id
    private Long gameModeId;
    @MapsId
    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "game_mode_id")
    private GameMode gameMode;
    @Column(nullable = false)
    private int hotPercent;
    @Column(nullable = false)
    private int midPercent;
    @Column(nullable = false)
    private long revision;

    public TierAssignmentSettings(GameMode gameMode) {
        this.gameMode = gameMode;
        this.gameModeId = gameMode.getId();
        hotPercent = TierCutoffs.defaultCutoffs().hotPct();
        midPercent = TierCutoffs.defaultCutoffs().midPct();
    }

    public boolean replace(TierCutoffs cutoffs) {
        if (hotPercent == cutoffs.hotPct() && midPercent == cutoffs.midPct()) return false;
        hotPercent = cutoffs.hotPct();
        midPercent = cutoffs.midPct();
        revision = Math.incrementExact(revision);
        return true;
    }

    @PrePersist
    @PreUpdate
    void validate() {
        new TierCutoffs(hotPercent, midPercent);
    }
}
