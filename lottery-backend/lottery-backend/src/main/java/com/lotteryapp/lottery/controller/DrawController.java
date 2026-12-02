package com.lotteryapp.lottery.controller;

import com.lotteryapp.lottery.dto.common.ApiResponse;
import com.lotteryapp.lottery.dto.common.PageResponse;
import com.lotteryapp.lottery.dto.draw.request.*;
import com.lotteryapp.lottery.dto.draw.response.*;
import com.lotteryapp.lottery.service.DrawService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/draws")
public class DrawController {

    private final DrawService drawService;
    private final com.lotteryapp.lottery.service.HistoryImportService historyImports;
    private final com.lotteryapp.lottery.service.SynchronizationService synchronization;

    public DrawController(DrawService drawService, com.lotteryapp.lottery.service.HistoryImportService historyImports,
            com.lotteryapp.lottery.service.SynchronizationService synchronization) {
        this.drawService = drawService;
        this.historyImports = historyImports;
        this.synchronization = synchronization;
    }

    @PostMapping("/sync/status")
    public ApiResponse<java.util.List<SynchronizationResponse>> synchronizationStatus(@Valid @RequestBody HistoryImportRequest request) {
        return ApiResponse.ok("Synchronization status loaded", synchronization.status(request.gameModeId()));
    }

    @PostMapping("/sync/check")
    public ApiResponse<java.util.List<SynchronizationResponse>> checkUpdates(@Valid @RequestBody HistoryImportRequest request) {
        return ApiResponse.ok("Update check requested", synchronization.checkNow(request.gameModeId()));
    }

    @PostMapping("/recheck")
    public ApiResponse<SynchronizationResponse> recheck(@Valid @RequestBody RecheckOfficialDataRequest request) {
        return ApiResponse.ok("Official recheck status loaded", synchronization.recheck(request));
    }

    @PostMapping("/import-status")
    public ApiResponse<HistoryImportResponse> importStatus(@Valid @RequestBody HistoryImportRequest request) {
        return ApiResponse.ok("History import status loaded",
                historyImports.queue(request.gameModeId(), null, null, false));
    }

    @PostMapping("/import-retry")
    public ApiResponse<HistoryImportResponse> retryImport(@Valid @RequestBody HistoryImportRequest request) {
        HistoryImportResponse result = historyImports.queue(request.gameModeId(), null, null, true);
        return ApiResponse.ok(result.status() == com.lotteryapp.lottery.domain.history.HistoryImportStatus.COMPLETE
                ? "History already complete" : "History import queued", result);
    }

    @PostMapping("/assign-time-slot")
    public ApiResponse<DrawResponse> assignTimeSlot(@Valid @RequestBody AssignDrawTimeSlotRequest request) {
        return drawService.assignTimeSlot(request);
    }

    @PostMapping("/latest")
    public ApiResponse<DrawBundleResponse> latest(@Valid @RequestBody GetLatestDrawRequest request) {
        return drawService.getLatest(request);
    }

    @PostMapping("/last5")
    public ApiResponse<DrawBundleResponse> last5(@Valid @RequestBody GetLastDrawsRequest request) {
        return drawService.getLast5(request);
    }

    @PostMapping("/by-date")
    public ApiResponse<DrawBundleResponse> byDate(@Valid @RequestBody GetDrawByDateRequest request) {
        return drawService.getByDate(request);
    }

    @PostMapping("/current-format")
    public ApiResponse<DrawBundleResponse> currentFormat(@Valid @RequestBody GetCurrentFormatDrawsRequest request) {
        return drawService.getCurrentFormat(request);
    }

    @PostMapping("/schedule")
    public ApiResponse<DrawScheduleResponse> schedule(@Valid @RequestBody GetDrawScheduleRequest request) {
        return drawService.getSchedule(request);
    }

    @PostMapping("/sync-status")
    public ApiResponse<DrawSyncStatusResponse> syncStatus(@Valid @RequestBody GetDrawSyncStatusRequest request) {
        return drawService.getSyncStatus(request);
    }

    @PostMapping("/upsert")
    public ApiResponse<DrawBundleResponse> upsert(@Valid @RequestBody UpsertDrawRequest request) {
        return drawService.upsert(request);
    }

    @PostMapping("/conflicts/list")
    public PageResponse<DrawConflictResponse> listConflicts(@Valid @RequestBody ListDrawConflictsRequest request) {
        return drawService.listConflicts(request);
    }

    @PostMapping("/conflicts/acknowledge")
    public ApiResponse<Void> acknowledge(@Valid @RequestBody AcknowledgeDrawConflictRequest request) {
        return drawService.acknowledgeConflict(request);
    }

    @PostMapping("/conflicts/claim-prompt")
    public ApiResponse<DrawConflictResponse> claimPrompt(@Valid @RequestBody AcknowledgeDrawConflictRequest request) {
        return drawService.claimConflictPrompt(request);
    }

    @PostMapping("/conflicts/resolve")
    public ApiResponse<Void> resolve(@Valid @RequestBody ResolveDrawConflictRequest request) {
        return drawService.resolveConflict(request);
    }
}
