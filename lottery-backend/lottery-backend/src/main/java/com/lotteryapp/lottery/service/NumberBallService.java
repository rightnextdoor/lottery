package com.lotteryapp.lottery.service;

import com.lotteryapp.common.exception.*;
import com.lotteryapp.lottery.domain.gamemode.*;
import com.lotteryapp.lottery.domain.numbers.*;
import com.lotteryapp.lottery.dto.common.ApiResponse;
import com.lotteryapp.lottery.dto.numberball.request.*;
import com.lotteryapp.lottery.dto.numberball.response.*;
import com.lotteryapp.lottery.repository.*;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDate;
import java.util.*;

@Service @RequiredArgsConstructor
public class NumberBallService {
    private final GameModeRepository gameModeRepository;
    private final NumberBallRepository numberBallRepository;
    private final DrawResultRepository draws;
    private static final Sort DEFAULT_SORT = Sort.by("numberValue");

    @Transactional(readOnly = true)
    public ApiResponse<GetNumberBallsResponse> getNumberBalls(GetNumberBallsRequest request) {
        var game = gameModeRepository.findById(request.getGameModeId()).orElseThrow(() -> new NotFoundException("GameMode not found"));
        var usage = usage(game);
        var white = numberBallRepository.findByGameModeIdAndPoolType(game.getId(), PoolType.WHITE, DEFAULT_SORT)
                .stream().map(ball -> toResponse(ball, usage)).toList();
        var red = numberBallRepository.findByGameModeIdAndPoolType(game.getId(), PoolType.RED, DEFAULT_SORT)
                .stream().map(ball -> toResponse(ball, usage)).toList();
        return ApiResponse.ok("NumberBalls loaded", new GetNumberBallsResponse(white, red));
    }

    @Transactional(readOnly = true)
    public ApiResponse<NumberBallResponse> getNumberBallDetail(GetNumberBallDetailRequest request) {
        var game = gameModeRepository.findById(request.getGameModeId()).orElseThrow(() -> new NotFoundException("GameMode not found"));
        var ball = numberBallRepository.findByGameModeIdAndPoolTypeAndNumberValue(game.getId(), request.getPoolType(), request.getNumberValue())
                .orElseThrow(() -> new NotFoundException("NumberBall not found"));
        return ApiResponse.ok("NumberBall loaded", toResponse(ball, usage(game)));
    }

    private Map<String, DrawResultRepository.NumberUsage> usage(GameMode game) {
        Map<String, DrawResultRepository.NumberUsage> result = new HashMap<>();
        for (var row : draws.numberUsage(game.getId(), game.getFormatVersion(), LocalDate.now(RuleChangeService.zoneFor(game))))
            result.put(row.getPoolType() + ":" + row.getNumberValue(), row);
        return result;
    }

    public List<NumberBall> initializeForGameMode(GameMode gameMode) {
        if (gameMode == null || gameMode.getId() == null) {
            throw new BadRequestException("GameMode is required", "GAME_MODE_REQUIRED", Map.of());
        }

        Rules rules = gameMode.getRules();
        if (rules == null) {
            throw new BadRequestException(
                    "Rules are required before initializing NumberBalls",
                    "RULES_REQUIRED",
                    Map.of("gameModeId", gameMode.getId())
            );
        }

        numberBallRepository.deleteByGameModeId(gameMode.getId());
        numberBallRepository.flush();

        List<NumberBall> created = new ArrayList<>();

        if (rules.getWhiteMin() != null && rules.getWhiteMax() != null) {
            created.addAll(createPool(gameMode, PoolType.WHITE, rules.getWhiteMin(), rules.getWhiteMax()));
        }

        if (rules.getRedPickCount() != null && rules.getRedPickCount() > 0
                && rules.getRedMin() != null && rules.getRedMax() != null) {
            created.addAll(createPool(gameMode, PoolType.RED, rules.getRedMin(), rules.getRedMax()));
        }

        return numberBallRepository.saveAll(created);
    }

    private List<NumberBall> createPool(GameMode gameMode, PoolType poolType, Integer min, Integer max) {
        if (min == null || max == null || min > max) {
            throw new BadRequestException(
                    "Invalid pool range",
                    "INVALID_POOL_RANGE",
                    Map.of(
                            "gameModeId", gameMode.getId(),
                            "poolType", poolType,
                            "min", min,
                            "max", max
                    )
            );
        }

        List<NumberBall> list = new ArrayList<>(Math.max(0, max - min + 1));
        for (int n = min; n <= max; n++) {
            NumberBall b = new NumberBall();
            b.setGameMode(gameMode);
            b.setPoolType(poolType);
            b.setNumberValue(n);

            b.setLastDrawnDate(null);
            b.setTotalCount(0);
            b.setTierCount(0);

            // Inventory rows do not store request-specific tier results.
            b.setTier(Tier.COLD);
            b.setStatusChange(StatusChange.NONE);

            list.add(b);
        }
        return list;
    }

    private NumberBallResponse toResponse(NumberBall ball, Map<String, DrawResultRepository.NumberUsage> usage) {
        var row = usage.get(ball.getPoolType() + ":" + ball.getNumberValue());
        return new NumberBallResponse(ball.getId(), ball.getGameMode().getId(), ball.getPoolType(), ball.getNumberValue(),
                row == null ? null : row.getLastDrawnDate(), row == null ? 0 : Math.toIntExact(row.getOccurrences()),
                null, null, null);
    }
}
