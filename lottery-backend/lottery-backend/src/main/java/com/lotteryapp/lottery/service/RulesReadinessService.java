package com.lotteryapp.lottery.service;

import com.lotteryapp.lottery.domain.gamemode.*;
import com.lotteryapp.lottery.domain.batch.generator.TicketGenerationRules;
import com.lotteryapp.lottery.dto.rules.response.RulesReadinessResponse;
import org.springframework.stereotype.Service;
import java.util.*;

@Service
public class RulesReadinessService {
    public RulesReadinessResponse inspect(Rules rules) {
        List<String> generation = new ArrayList<>(), checking = new ArrayList<>(), warnings = new ArrayList<>();
        if (rules == null) generation.add("Game rules are missing. Update the game rules.");
        else {
            try { TicketGenerationRules.validate(rules); }
            catch (RuntimeException error) { generation.add(error.getMessage() == null ? "Generation rules are incomplete" : error.getMessage()); }
            if (generation.isEmpty()) {
                var types = TicketGenerationRules.supported(rules);
                var conditions = rules.getWinningConditions();
                if (conditions == null || conditions.isEmpty()) checking.add("Winning conditions are missing. Update this game's winning conditions.");
                else {
                    try { RulesDefinition.from(rules).validated(); }
                    catch (RuntimeException error) { checking.add("Winning conditions are invalid: " + error.getMessage()); }
                    for (var type : types)
                        if (conditions.stream().noneMatch(c -> c != null && c.getPlayType() == type))
                            checking.add("Winning conditions are missing for " + type + ".");
                }
            }
        }
        if (!generation.isEmpty()) checking.add("Required ticket-format rules must be completed first.");
        if (generation.isEmpty() && !checking.isEmpty())
            warnings.add("Tickets can be generated, but winning checks are unavailable until the game's winning conditions are updated.");
        return new RulesReadinessResponse(generation.isEmpty(), generation.isEmpty() && checking.isEmpty(),
                List.copyOf(generation), List.copyOf(checking), List.copyOf(warnings));
    }
}
