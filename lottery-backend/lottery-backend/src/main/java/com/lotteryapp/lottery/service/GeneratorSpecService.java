package com.lotteryapp.lottery.service;

import com.lotteryapp.common.exception.BadRequestException;
import com.lotteryapp.common.exception.NotFoundException;
import com.lotteryapp.lottery.domain.batch.generator.SavedGeneratorSpec;
import com.lotteryapp.lottery.domain.gamemode.GameMode;
import com.lotteryapp.lottery.dto.common.ApiResponse;
import com.lotteryapp.lottery.dto.generatorspec.request.*;
import com.lotteryapp.lottery.dto.generatorspec.response.GeneratorSpecResponse;
import com.lotteryapp.lottery.repository.GameModeRepository;
import com.lotteryapp.lottery.repository.SavedGeneratorSpecRepository;
import jakarta.transaction.Transactional;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class GeneratorSpecService {

    private final SavedGeneratorSpecRepository specRepository;
    private final GameModeRepository gameModeRepository;
    private final TicketSelectionService ticketSelections;
    private final RuleChangeService ruleChanges;

    public GeneratorSpecService(
            SavedGeneratorSpecRepository specRepository,
            GameModeRepository gameModeRepository,
            TicketSelectionService ticketSelections, RuleChangeService ruleChanges
    ) {
        this.specRepository = specRepository;
        this.gameModeRepository = gameModeRepository;
        this.ticketSelections = ticketSelections; this.ruleChanges = ruleChanges;
    }

    @Transactional
    public ApiResponse<GeneratorSpecResponse> create(CreateGeneratorSpecRequest request) {
        if (request == null) throw new BadRequestException("Request body is required");
        Long gameModeId = requireGameModeId(request.getGameModeId());
        validateTicketCount(request.getTicketCount());

        GameMode gameMode = ruleChanges.activateDueForGame(gameModeId);
        gameMode.requireAvailable();

        ticketSelections.resolve(gameMode, request.getWhiteGroupId(), request.getRedGroupId(),
                request.getMainCombinationId(), request.getBonusCombinationId());
        var playCounts = validatePlayCounts(gameMode, request.getTicketCount(), request.getPlayTypeCounts());

        SavedGeneratorSpec spec = SavedGeneratorSpec.builder()
                .gameMode(gameMode)
                .ticketCount(request.getTicketCount())
                .whiteGroupId(request.getWhiteGroupId())
                .redGroupId(request.getRedGroupId())
                .mainCombinationId(request.getMainCombinationId())
                .bonusCombinationId(request.getBonusCombinationId())
                .playTypeCounts(playCounts)
                .excludeLastDrawNumbers(request.isExcludeLastDrawNumbers())
                .build();

        SavedGeneratorSpec saved = specRepository.save(spec);

        return ApiResponse.ok("Generator spec created", toResponse(saved));
    }

    @Transactional
    public ApiResponse<GeneratorSpecResponse> update(UpdateGeneratorSpecRequest request) {
        if (request == null) throw new BadRequestException("Request body is required");
        Long gameModeId = requireGameModeId(request.getGameModeId());
        Long id = requireId(request.getId());
        validateTicketCount(request.getTicketCount());

        GameMode gameMode = ruleChanges.activateDueForGame(gameModeId);
        gameMode.requireAvailable();
        ticketSelections.resolve(gameMode, request.getWhiteGroupId(), request.getRedGroupId(),
                request.getMainCombinationId(), request.getBonusCombinationId());
        var playCounts = validatePlayCounts(gameMode, request.getTicketCount(), request.getPlayTypeCounts());

        SavedGeneratorSpec spec = specRepository.findByIdAndGameModeId(id, gameModeId)
                .orElseThrow(() -> new NotFoundException("Generator spec not found: " + id));

        spec.setTicketCount(request.getTicketCount());
        spec.setWhiteGroupId(request.getWhiteGroupId());
        spec.setRedGroupId(request.getRedGroupId());
        spec.setMainCombinationId(request.getMainCombinationId());
        spec.setBonusCombinationId(request.getBonusCombinationId());
        spec.getPlayTypeCounts().clear(); spec.getPlayTypeCounts().putAll(playCounts);
        spec.setExcludeLastDrawNumbers(request.isExcludeLastDrawNumbers());

        SavedGeneratorSpec saved = specRepository.save(spec);

        return ApiResponse.ok("Generator spec updated", toResponse(saved));
    }

    @Transactional
    public ApiResponse<List<GeneratorSpecResponse>> list(ListGeneratorSpecsRequest request) {
        if (request == null) throw new BadRequestException("Request body is required");
        Long gameModeId = requireGameModeId(request.getGameModeId());

        // Ensure game exists (nice UX instead of silently returning empty)
        if (!gameModeRepository.existsById(gameModeId)) {
            throw new NotFoundException("GameMode not found: " + gameModeId);
        }

        List<GeneratorSpecResponse> items = specRepository.findByGameModeId(gameModeId)
                .stream()
                .map(this::toResponse)
                .toList();

        return ApiResponse.ok("Generator specs loaded", items);
    }

    @Transactional
    public ApiResponse<Void> delete(DeleteGeneratorSpecRequest request) {
        if (request == null) throw new BadRequestException("Request body is required");
        Long gameModeId = requireGameModeId(request.getGameModeId());
        Long id = requireId(request.getId());

        SavedGeneratorSpec spec = specRepository.findByIdAndGameModeId(id, gameModeId)
                .orElseThrow(() -> new NotFoundException("Generator spec not found: " + id));

        specRepository.delete(spec);

        return ApiResponse.ok("Generator spec deleted", null);
    }

    private GeneratorSpecResponse toResponse(SavedGeneratorSpec spec) {
        return GeneratorSpecResponse.builder()
                .id(spec.getId())
                .gameModeId(spec.getGameMode() != null ? spec.getGameMode().getId() : null)
                .ticketCount(spec.getTicketCount())
                .whiteGroupId(spec.getWhiteGroupId())
                .redGroupId(spec.getRedGroupId())
                .mainCombinationId(spec.getMainCombinationId())
                .bonusCombinationId(spec.getBonusCombinationId())
                .playTypeCounts(new java.util.LinkedHashMap<>(spec.getPlayTypeCounts()))
                .excludeLastDrawNumbers(spec.isExcludeLastDrawNumbers())
                .build();
    }

    private Long requireGameModeId(Long gameModeId) {
        if (gameModeId == null) throw new BadRequestException("gameModeId is required");
        return gameModeId;
    }

    private java.util.Map<com.lotteryapp.lottery.domain.gamemode.PlayType, Integer> validatePlayCounts(GameMode game, int count,
            java.util.Map<com.lotteryapp.lottery.domain.gamemode.PlayType, Integer> requested) {
        if (game.getRules() == null) throw new BadRequestException("Active rules are required to save generator selections");
        try { return com.lotteryapp.lottery.domain.batch.generator.TicketGenerationRules.allocations(game.getRules(), count, requested); }
        catch (IllegalArgumentException error) { throw new BadRequestException(error.getMessage()); }
    }

    private Long requireId(Long id) {
        if (id == null) throw new BadRequestException("id is required");
        return id;
    }

    private void validateTicketCount(int ticketCount) {
        if (ticketCount < 1) throw new BadRequestException("ticketCount must be >= 1");
    }
}
