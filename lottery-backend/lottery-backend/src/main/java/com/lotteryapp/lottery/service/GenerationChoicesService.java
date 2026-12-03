package com.lotteryapp.lottery.service;

import com.lotteryapp.common.exception.BadRequestException;
import com.lotteryapp.lottery.domain.batch.generator.*;
import com.lotteryapp.lottery.domain.gamemode.GameMode;
import com.lotteryapp.lottery.dto.ticketgen.request.*;
import com.lotteryapp.lottery.dto.ticketgen.response.GenerationChoicesResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;
import java.time.LocalDate;
import java.util.*;

@Service @RequiredArgsConstructor
public class GenerationChoicesService {
    private final RuleChangeService rules;
    private final LegacyGenerationMigrationService migration;
    private final TicketSelectionService selections;
    private final DrawScheduleService schedules;
    private final JsonMapper mapper = JsonMapper.builder().build();

    @Transactional
    public GenerationChoicesResponse get(Long gameId) {
        var game = rules.activateDueForGame(gameId);
        return response(game, migration.initialize(game));
    }

    @Transactional
    public GenerationChoicesResponse update(GenerateBatchRequest request) {
        var game = rules.activateDueForGame(request.gameModeId());
        save(game, request);
        return response(game, migration.initialize(game));
    }

    @Transactional
    public GenerationChoicesResponse reset(Long gameId) {
        var game = rules.activateDueForGame(gameId);
        var profile = migration.initialize(game);
        if (profile.getChoicesJson() != null) {
            profile.setChoicesJson(null);
            profile.setRevision(profile.getRevision() + 1);
        }
        return response(game, profile);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public long save(GameMode game, GenerateBatchRequest request) {
        var normalized = normalize(game, request);
        var profile = migration.initialize(game);
        String json = mapper.writeValueAsString(normalized);
        if (!json.equals(profile.getChoicesJson())) {
            profile.setChoicesJson(json);
            profile.setFormatVersion(game.getFormatVersion());
            profile.setRevision(profile.getRevision() + 1);
        }
        return profile.getRevision();
    }

    public GenerateBatchRequest normalize(GameMode game, GenerateBatchRequest request) {
        game.requireAvailable();
        if (request == null || !game.getId().equals(request.gameModeId()))
            throw new BadRequestException("A matching gameModeId is required");
        if (game.getRules() == null) throw new BadRequestException("Active rules are required");
        try { TicketGenerationRules.validate(game.getRules()); }
        catch (IllegalArgumentException error) { throw new BadRequestException(error.getMessage()); }
        if (request.ticketSpecs() == null || request.ticketSpecs().isEmpty() || request.ticketSpecs().size() > 100)
            throw new BadRequestException("Provide between 1 and 100 ticket specs");
        long total = 0;
        List<TicketSpecRequest> specs = new ArrayList<>();
        for (var spec : request.ticketSpecs()) {
            if (spec == null || spec.resolvedTicketCount() < 1 || spec.resolvedTicketCount() > 1000)
                throw new BadRequestException("Each spec must request between 1 and 1000 tickets");
            total += spec.resolvedTicketCount();
            selections.resolve(game, spec.mainCombinationId(), spec.bonusCombinationId());
            try { TicketGenerationRules.allocations(game.getRules(), spec.resolvedTicketCount(), spec.playTypeCounts()); }
            catch (IllegalArgumentException error) { throw new BadRequestException(error.getMessage()); }
            specs.add(new TicketSpecRequest(spec.resolvedTicketCount(), spec.mainCombinationId(), spec.bonusCombinationId(),
                    spec.playTypeCounts() == null ? Map.of() : new TreeMap<>(spec.playTypeCounts())));
        }
        if (total > 1000) throw new BadRequestException("A preview batch may contain at most 1000 tickets");
        LocalDate today = LocalDate.now(RuleChangeService.zoneFor(game));
        if (request.startDate() != null && request.startDate().isAfter(today)
                || request.endDate() != null && request.endDate().isAfter(today))
            throw new BadRequestException("Generation dates cannot be in the future");
        LocalDate start = request.startDate() == null ? game.getRules().getFormatStartDate() : request.startDate();
        if (start != null && game.getRules().getFormatStartDate() != null && start.isBefore(game.getRules().getFormatStartDate()))
            start = game.getRules().getFormatStartDate();
        if (start != null && request.endDate() != null && request.endDate().isBefore(start))
            throw new BadRequestException("endDate must be on or after the effective start date");
        return new GenerateBatchRequest(game.getId(), List.copyOf(specs),
                request.startDate() == null ? null : start, request.endDate(),
                schedules.resolveSlot(game, request.drawSlot()), request.resolvedFavor(), request.resolvedExclude());
    }

    private GenerateBatchRequest defaults(GameMode game) {
        var slots = schedules.slots(game);
        return new GenerateBatchRequest(game.getId(), List.of(new TicketSpecRequest(1, null, null, Map.of())),
                null, null, slots.size() == 1 ? slots.get(0).slotKey() : null, true, true);
    }

    private GenerationChoicesResponse response(GameMode game, GameGenerationChoices profile) {
        List<String> warnings = new ArrayList<>();
        if (profile.getMigrationWarningsJson() != null)
            warnings.addAll(mapper.readValue(profile.getMigrationWarningsJson(), new TypeReference<List<String>>() {}));
        GenerateBatchRequest value = defaults(game);
        boolean valid = true;
        try {
            if (profile.getChoicesJson() != null)
                value = mapper.readValue(profile.getChoicesJson(), GenerateBatchRequest.class);
            normalize(game, value);
        } catch (RuntimeException error) {
            valid = false;
            warnings.add("Generation choices need updating: " + error.getMessage());
        }
        return new GenerationChoicesResponse(game.getId(), game.getFormatVersion(), profile.getRevision(),
                profile.getChoicesJson() != null, valid, game.getRules() == null ? null : game.getRules().getFormatStartDate(),
                value, List.copyOf(warnings));
    }
}
