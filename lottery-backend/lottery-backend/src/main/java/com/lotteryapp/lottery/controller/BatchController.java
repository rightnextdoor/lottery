package com.lotteryapp.lottery.controller;

import com.lotteryapp.lottery.dto.batch.request.*;
import com.lotteryapp.lottery.dto.batch.response.*;
import com.lotteryapp.lottery.service.BatchService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/batches")
public class BatchController {

    private final BatchService batchService;
    private final com.lotteryapp.lottery.service.BatchRetentionService retention;

    @PostMapping("/retention/review")
    public BatchRetentionReviewResponse reviewRetention(@Valid @RequestBody ReviewBatchRetentionRequest request) {
        return retention.review(request);
    }

    @PostMapping("/retention/confirm")
    public BatchRetentionConfirmationResponse confirmRetention(@Valid @RequestBody ConfirmBatchRetentionRequest request) {
        return retention.confirm(request);
    }
    private final com.lotteryapp.lottery.service.BatchInboxService inbox;
    private final com.lotteryapp.lottery.service.BatchCheckerService checker;

    @PostMapping("/needs-checking")
    public BatchInboxResponse needsChecking(@Valid @RequestBody ListBatchesRequest request) {
        return batchService.needsChecking(request);
    }
    @PostMapping("/notification")
    public BatchNotificationResponse notification() {
        inbox.refresh();
        return inbox.notification();
    }
    @PostMapping("/notification/acknowledge")
    public BatchNotificationResponse acknowledge(@Valid @RequestBody AcknowledgeBatchInboxRequest request) {
        return inbox.acknowledge(request.throughRevision());
    }
    @PostMapping("/assign-draw")
    public SavedBatchResponse assign(@Valid @RequestBody AssignBatchDrawRequest request) {
        return batchService.assignDraw(request);
    }
    @PostMapping("/eligible-draws")
    public EligibleBatchDrawsResponse eligibleDraws(@Valid @RequestBody GetEligibleBatchDrawsRequest request) {
        return checker.eligibleDraws(request);
    }

    @PostMapping("/check-many")
    public BulkBatchCheckResponse checkMany(@Valid @RequestBody BulkBatchCheckRequest request) {
        return checker.checkMany(request);
    }

    @PostMapping("/save")
    public SavedBatchResponse save(@Valid @RequestBody SaveBatchRequest request) {
        return batchService.saveBatch(request);
    }

    @PostMapping("/list")
    public Page<SavedBatchResponse> list(@Valid @RequestBody ListBatchesRequest request) {
        return batchService.listBatches(request);
    }

    @PostMapping("/detail")
    public SavedBatchResponse detail(@Valid @RequestBody GetBatchDetailRequest request) {
        return batchService.getBatchDetail(request);
    }

    @PostMapping("/delete")
    public void delete(@Valid @RequestBody DeleteBatchRequest request) {
        batchService.deleteBatch(request);
    }

    @PostMapping("/keep-forever")
    public SavedBatchResponse keepForever(@Valid @RequestBody UpdateKeepForeverRequest request) {
        return batchService.updateKeepForever(request);
    }

    @PostMapping("/check")
    public BatchCheckResponse check(@Valid @RequestBody BatchCheckRequest request) {
        return batchService.checkBatch(request);
    }
}
