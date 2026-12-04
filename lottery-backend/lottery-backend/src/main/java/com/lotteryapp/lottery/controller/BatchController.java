package com.lotteryapp.lottery.controller;

import com.lotteryapp.lottery.dto.batch.request.*;
import com.lotteryapp.lottery.dto.batch.response.*;
import com.lotteryapp.lottery.service.*;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import com.lotteryapp.lottery.dto.common.ListResponse;
import com.lotteryapp.lottery.dto.common.IdRequest;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/batches")
public class BatchController {
    private final BatchService batchService;
    private final BatchRetentionService retention;
    private final BatchCheckerService checker;
    private final BatchNotificationStream notifications;

    @PostMapping("/save")
    public SaveBatchResponse save(@Valid @RequestBody SaveBatchRequest request) {
        return batchService.saveBatch(request);
    }

    @PostMapping("/list")
    public ListResponse<BatchListItemResponse> list(@Valid @RequestBody ListBatchesRequest request) {
        return batchService.listBatches(request);
    }

    @PostMapping("/detail")
    public BatchDetailResponse detail(@Valid @RequestBody IdRequest request) {
        return batchService.getBatchDetail(request.id());
    }

    @DeleteMapping("/delete")
    public com.lotteryapp.lottery.dto.common.MessageResponse delete(@Valid @RequestBody IdRequest request) {
        return batchService.deleteBatch(request.id());
    }

    @PatchMapping("/keep-forever")
    public BatchRetentionUpdateResponse keepForever(@Valid @RequestBody UpdateKeepForeverRequest request) {
        return batchService.updateKeepForever(request);
    }

    @PatchMapping("/update-scheduled-draw")
    public BatchScheduleUpdateResponse updateScheduledDraw(@Valid @RequestBody UpdateScheduledDrawRequest request) {
        return batchService.updateScheduledDraw(request);
    }

    @PostMapping("/needs-checking")
    public BatchInboxResponse needsChecking(@Valid @RequestBody ListBatchesRequest request) {
        return batchService.needsChecking(request);
    }

    @GetMapping(value = "/notification/events", produces = org.springframework.http.MediaType.TEXT_EVENT_STREAM_VALUE)
    public org.springframework.web.servlet.mvc.method.annotation.SseEmitter notificationEvents() {
        return notifications.subscribe();
    }

    @PostMapping("/check")
    public BulkBatchCheckResponse check(@Valid @RequestBody CheckBatchesRequest request) {
        return checker.checkBatches(request);
    }

    @PostMapping("/retention/review")
    public BatchRetentionReviewResponse reviewRetention(@Valid @RequestBody ReviewBatchRetentionRequest request) {
        return retention.review(request);
    }

    @PostMapping("/retention/confirm")
    public BatchRetentionConfirmationResponse confirmRetention(@Valid @RequestBody ConfirmBatchRetentionRequest request) {
        return retention.confirm(request);
    }
}
