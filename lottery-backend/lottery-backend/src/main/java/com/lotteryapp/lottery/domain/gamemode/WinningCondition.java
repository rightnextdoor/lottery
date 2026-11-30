package com.lotteryapp.lottery.domain.gamemode;

import jakarta.persistence.*;
import lombok.*;

@Embeddable
@Getter @Setter
@NoArgsConstructor @AllArgsConstructor
public class WinningCondition {
    @Enumerated(EnumType.STRING)
    @Column(name = "play_type", nullable = false, length = 20)
    private PlayType playType;

    @Column(name = "white_matches", nullable = false)
    private int whiteMatches;

    @Column(name = "red_matches", nullable = false)
    private int redMatches;
}
