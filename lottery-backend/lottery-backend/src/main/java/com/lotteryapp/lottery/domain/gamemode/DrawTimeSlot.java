package com.lotteryapp.lottery.domain.gamemode;

import jakarta.persistence.*;
import lombok.*;
import java.time.LocalTime;
import java.util.EnumSet;
import java.util.Set;

@Entity
@Table(name = "draw_time_slot", uniqueConstraints =
        @UniqueConstraint(name = "uk_draw_slot_game_key", columnNames = {"game_mode_id", "slot_key"}))
@Getter @Setter
@NoArgsConstructor
public class DrawTimeSlot {
    public static final String DEFAULT = "DEFAULT";
    public static final String UNASSIGNED = "LEGACY_UNASSIGNED";

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "game_mode_id", nullable = false)
    private GameMode gameMode;

    @Column(name = "slot_key", nullable = false, length = 40)
    private String slotKey;

    @Column(nullable = false, length = 80)
    private String label;

    @Column(name = "draw_time_local", nullable = false)
    private LocalTime drawTimeLocal;

    @Column(name = "draw_time_zone_id", nullable = false, length = 60)
    private String drawTimeZoneId;

    @Column(name = "day_mask", nullable = false)
    private int dayMask;

    @Transient
    public Set<DrawDay> getDrawDays() {
        Set<DrawDay> days = EnumSet.noneOf(DrawDay.class);
        for (DrawDay day : DrawDay.values()) {
            if ((dayMask & (1 << day.ordinal())) != 0) days.add(day);
        }
        return days;
    }

    public void setDrawDays(Set<DrawDay> _days) {
        dayMask = 0;
        for (DrawDay day : _days) dayMask |= 1 << day.ordinal();
    }
}
