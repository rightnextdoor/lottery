package com.lotteryapp.lottery.service;

import com.lotteryapp.common.exception.BadRequestException;
import com.lotteryapp.common.exception.NotFoundException;
import com.lotteryapp.lottery.application.numbers.GameModeTierWindowResolver;
import com.lotteryapp.lottery.application.numbers.NumberBallLifecycleService;
import com.lotteryapp.lottery.dto.common.ApiResponse;
import com.lotteryapp.lottery.dto.tier.request.*;
import com.lotteryapp.lottery.dto.tier.response.*;
import com.lotteryapp.lottery.repository.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDate;

@Service @RequiredArgsConstructor
public class TierService {
    private final GameModeRepository gameModeRepository;
    private final DrawResultRepository drawResultRepository;
    private final NumberBallService numberBallService;
    private final NumberBallLifecycleService numberBallLifecycleService;
    private final HistoryImportService historyImports;
    private final TierAnalysisService analyses;

    public ApiResponse<TierAnalysisMatrixResponse> getTierMatrix(GetTierMatrixRequest request) {
        return ApiResponse.ok("Tier analysis loaded", analyses.matrix(request));
    }

    public ApiResponse<TierAnalysisListResponse> getTierList(GetTierListRequest request) {
        return ApiResponse.ok("Tier list loaded", analyses.list(request));
    }

    /**
     * Legacy generator range only. Analysis requests never read or change these shared dates.
     */
    @Transactional
    public ApiResponse<UpdateTierRangeResponse> updateTierRange(UpdateTierRangeRequest request) {
        Long gameModeId = request.getGameModeId();
        validateTierRangeDates(request.getTierRangeStartDate(), request.getTierRangeEndDate());
        historyImports.requireReady(gameModeId, request.getTierRangeStartDate(), request.getTierRangeEndDate(), null, 0);
        var game = gameModeRepository.findById(gameModeId).orElseThrow(() -> new NotFoundException("GameMode not found"));
        game.setTierRangeStartDate(request.getTierRangeStartDate());
        game.setTierRangeEndDate(request.getTierRangeEndDate());
        var window = GameModeTierWindowResolver.resolve(game, LocalDate.now());
        var history = drawResultRepository.findByGameModeIdAndDrawDateBetweenOrderByDrawDateAsc(
                game.getId(), window.start(), window.end());
        var balls = numberBallService.getBallsByGameModeId(game.getId());
        numberBallLifecycleService.recalculateTiers(game, history, balls);
        numberBallService.saveAll(balls);
        return ApiResponse.ok("Legacy tier range updated",
                new UpdateTierRangeResponse(game.getId(), game.getTierRangeStartDate(), game.getTierRangeEndDate()));
    }

    private void validateTierRangeDates(LocalDate start, LocalDate end) {
        LocalDate today = LocalDate.now();
        if (start != null && start.isAfter(today)) throw new BadRequestException("tierRangeStartDate cannot be in the future");
        if (end != null && end.isAfter(today)) throw new BadRequestException("tierRangeEndDate cannot be in the future");
        if (start != null && end != null && start.isAfter(end))
            throw new BadRequestException("tierRangeStartDate must be <= tierRangeEndDate");
    }
}
