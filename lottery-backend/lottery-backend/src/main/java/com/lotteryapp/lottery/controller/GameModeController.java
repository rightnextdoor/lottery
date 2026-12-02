package com.lotteryapp.lottery.controller;

import com.lotteryapp.lottery.dto.common.ApiResponse;
import com.lotteryapp.lottery.dto.gamemode.request.*;
import com.lotteryapp.lottery.dto.gamemode.response.GameModeResponse;
import com.lotteryapp.lottery.dto.gamemode.response.SearchGameModesResponse;
import com.lotteryapp.lottery.service.GameModeService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/game-modes")
public class GameModeController {

    private final GameModeService gameModeService;

    public GameModeController(GameModeService gameModeService) {
        this.gameModeService = gameModeService;
    }

    @PostMapping("/search")
    public SearchGameModesResponse search(@RequestBody(required = false) SearchGameModesRequest request) {
        return gameModeService.search(request);
    }

    @PostMapping("/by-state")
    public ApiResponse<List<GameModeResponse>> listByState(@Valid @RequestBody ListGameModesByStateRequest request) {
        return gameModeService.listByState(request);
    }

    @PostMapping("/refresh-catalog")
    public ApiResponse<List<GameModeResponse>> refreshCatalog(
            @Valid @RequestBody ListGameModesByStateRequest request) {
        return gameModeService.refreshCatalog(request);
    }

    @PostMapping("/refresh-schedule")
    public ApiResponse<GameModeResponse> refreshSchedule(
            @Valid @RequestBody GetGameModeDetailRequest request) {
        return gameModeService.refreshSchedule(request);
    }

    @PostMapping("/catalog-status")
    public ApiResponse<?> catalogStatus(@Valid @RequestBody ListGameModesByStateRequest request) {
        return gameModeService.catalogStatus(request);
    }
    @PostMapping("/merge")
    public ApiResponse<?> merge(@Valid @RequestBody MergeGamesRequest request) {
        return gameModeService.merge(request);
    }
    @PostMapping("/notices")
    public ApiResponse<?> notices() { return gameModeService.notices(); }
    @PostMapping("/notices/cleanup")
    public ApiResponse<?> cleanupNotice(@Valid @RequestBody CleanupGameNoticeRequest request) {
        return gameModeService.cleanupNotice(request);
    }

    @PostMapping("/detail")
    public ApiResponse<GameModeResponse> detail(@Valid @RequestBody GetGameModeDetailRequest request) {
        return gameModeService.detail(request);
    }

    @PostMapping("/create")
    public ApiResponse<GameModeResponse> create(@Valid @RequestBody CreateGameModeRequest request) {
        return gameModeService.create(request);
    }

    @PostMapping("/update")
    public ApiResponse<GameModeResponse> update(@Valid @RequestBody UpdateGameModeRequest request) {
        return gameModeService.update(request);
    }

    @PostMapping("/conflicts/list")
    public ApiResponse<?> conflicts(@Valid @RequestBody GetGameFieldConflictsRequest request) {
        return gameModeService.fieldConflicts(request);
    }

    @PostMapping("/conflicts/claim-prompt")
    public ApiResponse<?> claimPrompt(@Valid @RequestBody GameFieldConflictRequest request) {
        return gameModeService.claimFieldPrompt(request);
    }

    @PostMapping("/conflicts/resolve")
    public ApiResponse<?> resolveConflict(@Valid @RequestBody GameFieldConflictRequest request) {
        return gameModeService.resolveFieldConflict(request);
    }

    @PostMapping("/delete")
    public ApiResponse<Void> delete(@Valid @RequestBody DeleteGameModeRequest request) {
        return gameModeService.delete(request);
    }
}
