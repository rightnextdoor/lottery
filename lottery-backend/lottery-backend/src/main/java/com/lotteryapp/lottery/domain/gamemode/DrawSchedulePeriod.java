package com.lotteryapp.lottery.domain.gamemode;

import jakarta.persistence.*;
import lombok.*;
import java.time.*;
import java.util.*;

@Embeddable @Getter @Setter @NoArgsConstructor
public class DrawSchedulePeriod {
    private String slotKey;
    private LocalDate startDate;
    private LocalDate endDate;
    private int dayMask;
    @Column(length = 1000)
    private String sourceRef;
    public Set<DrawDay> days() {
        Set<DrawDay> result = EnumSet.noneOf(DrawDay.class);
        for (DrawDay day : DrawDay.values()) if ((dayMask & 1 << day.ordinal()) != 0) result.add(day);
        return result;
    }
    public void days(Set<DrawDay> days) {
        dayMask = 0;
        for (DrawDay day : days) dayMask |= 1 << day.ordinal();
    }
}

