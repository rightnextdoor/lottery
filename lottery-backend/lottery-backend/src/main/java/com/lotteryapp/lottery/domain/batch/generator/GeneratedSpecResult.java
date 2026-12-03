package com.lotteryapp.lottery.domain.batch.generator;

import lombok.Getter;
import java.util.*;

@Getter
public class GeneratedSpecResult {
    private final int specNumber;
    private final int ticketCount;
    private final Long mainCombinationId;
    private final Long bonusCombinationId;
    private final boolean favorFrequentlyDrawnNumbers;
    private final boolean excludeLastDrawNumbers;
    private final List<GeneratedSpecTicket> tickets = new ArrayList<>();
    private final List<String> warnings = new ArrayList<>();

    public GeneratedSpecResult(int specNumber, GeneratorSpec spec, GeneratorContext context) {
        this.specNumber = specNumber; ticketCount = spec.ticketCount();
        mainCombinationId = spec.mainCombination() == null ? null : spec.mainCombination().getId();
        bonusCombinationId = spec.bonusCombination() == null ? null : spec.bonusCombination().getId();
        favorFrequentlyDrawnNumbers = context.favorFrequentlyDrawnNumbers();
        excludeLastDrawNumbers = context.excludeLastDrawNumbers();
    }

    public void addTicket(GeneratedSpecTicket ticket) { tickets.add(ticket); }
    public void warn(String message) { if (!warnings.contains(message)) warnings.add(message); }
}
