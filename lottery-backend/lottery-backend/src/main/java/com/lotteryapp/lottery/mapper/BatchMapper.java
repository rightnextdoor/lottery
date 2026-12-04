package com.lotteryapp.lottery.mapper;

import com.lotteryapp.lottery.domain.batch.*;
import com.lotteryapp.lottery.domain.gamemode.*;
import com.lotteryapp.lottery.domain.numbers.PoolType;
import com.lotteryapp.lottery.dto.batch.request.*;
import com.lotteryapp.lottery.dto.batch.response.*;
import org.springframework.stereotype.Component;
import java.time.Instant;
import java.util.*;

@Component
public class BatchMapper {
    public SavedBatch toEntity(SaveBatchRequest request, GameMode game, String name, String slot,
            String originalRulesJson, Instant createdAt) {
        return SavedBatch.builder().gameMode(game).name(name).createdAt(createdAt)
                .keepForever(Boolean.TRUE.equals(request.keepForever())).checked(false)
                .drawSlot(slot).originalRulesJson(originalRulesJson).build();
    }

    public Ticket toEntity(SavedTicketRequest request, int specNumber, SavedBatch batch, PlayType playType) {
        Ticket ticket = Ticket.builder().savedBatch(batch).specNumber(specNumber)
                .ticketNumber(request.ticketNumber()).playType(playType).build();
        List<TicketPick> picks = new ArrayList<>();
        mapPicks(ticket, PoolType.WHITE, request.picks().white(), picks);
        mapPicks(ticket, PoolType.RED, request.picks().red(), picks);
        ticket.setPicks(picks);
        return ticket;
    }

    private void mapPicks(Ticket ticket, PoolType pool, List<Integer> numbers, List<TicketPick> picks) {
        for (int i = 0; i < numbers.size(); i++)
            picks.add(TicketPick.builder().ticket(ticket).poolType(pool).position(i + 1).numberValue(numbers.get(i)).build());
    }

    private BatchSummaryResponse toSummary(SavedBatch batch, GameMode game, int ticketCount) {
        return BatchSummaryResponse.builder()
                .batchId(batch == null ? null : batch.getId())
                .batchName(batch == null ? null : batch.getName())
                .gameName(game.getDisplayName())
                .ticketCount(ticketCount)
                .assignedDrawDate(batch == null ? null : batch.getAssignedDrawDate())
                .assignedDrawAt(batch == null ? null : batch.getAssignedDrawAt())
                .drawSlot(batch == null ? null : batch.getDrawSlot())
                .build();
    }

    public SaveBatchResponse toSaveResponse(SavedBatch batch, GameMode game, int requested, int saved,
            List<SaveTicketFailureResponse> failures) {
        return SaveBatchResponse.builder()
                .batch(toSummary(batch, game, saved))
                .requestedTicketCount(requested)
                .savedTicketCount(saved)
                .failedTicketCount(failures.size())
                .hasFailures(!failures.isEmpty())
                .saveFailures(List.copyOf(failures))
                .build();
    }

    public BatchListItemResponse toListItemResponse(SavedBatch batch, int ticketCount, boolean canRetry) {
        return BatchListItemResponse.builder()
                .batch(toSummary(batch, batch.getGameMode(), ticketCount))
                .createdAt(batch.getCreatedAt())
                .lastActivityAt(batch.getLastActivityAt())
                .status(batch.getStatus().name())
                .keepForever(Boolean.TRUE.equals(batch.getKeepForever()))
                .expiresAt(batch.getExpiresAt())
                .invalidReason(batch.getInvalidReason())
                .assignmentError(batch.getAssignmentError())
                .checkFailures(toCheckFailures(batch))
                .canRetry(canRetry)
                .build();
    }

    public BatchDetailResponse toDetailResponse(SavedBatch batch) {
        var tickets = batch.getTickets().stream()
                .sorted(Comparator.comparing(Ticket::getSpecNumber).thenComparing(Ticket::getTicketNumber))
                .map(this::toTicketNumbersResponse).toList();
        return BatchDetailResponse.builder()
                .batch(toSummary(batch, batch.getGameMode(), tickets.size()))
                .createdAt(batch.getCreatedAt())
                .status(batch.getStatus().name())
                .keepForever(Boolean.TRUE.equals(batch.getKeepForever()))
                .expiresAt(batch.getExpiresAt())
                .tickets(tickets)
                .invalidReason(batch.getInvalidReason())
                .assignmentError(batch.getAssignmentError())
                .checkFailures(toCheckFailures(batch))
                .build();
    }

    private BatchTicketNumbersResponse toTicketNumbersResponse(Ticket ticket) {
        return BatchTicketNumbersResponse.builder()
                .white(toNumbers(ticket, PoolType.WHITE))
                .red(toNumbers(ticket, PoolType.RED))
                .build();
    }

    public TicketCheckResponse toTicketCheckResponse(Ticket ticket, TicketCheckStatus status) {
        return TicketCheckResponse.builder()
                .white(toNumbers(ticket, PoolType.WHITE))
                .red(toNumbers(ticket, PoolType.RED))
                .status(status)
                .build();
    }

    public BatchCheckErrorResponse toCheckErrorResponse(CheckFailureResponse failure, Integer ticketNumber) {
        return BatchCheckErrorResponse.builder()
                .ticketNumber(ticketNumber)
                .errorCode(failure.errorCode())
                .message(failure.message())
                .retryable(failure.retryable())
                .build();
    }

    public BatchCheckResponse toCheckResponse(Long batchId, String status, java.time.LocalDate date,
            String slot, List<TicketCheckResponse> tickets, List<BatchCheckErrorResponse> errors) {
        return BatchCheckResponse.builder()
                .batchId(batchId)
                .status(status)
                .ticketCount(tickets.size())
                .wonCount((int) tickets.stream().filter(ticket -> ticket.status() == TicketCheckStatus.WON).count())
                .drawDate(date)
                .drawSlot(slot)
                .tickets(List.copyOf(tickets))
                .errors(List.copyOf(errors))
                .build();
    }

    public BulkBatchCheckResponse toCheckResponse(List<BatchCheckResponse> batches) {
        return BulkBatchCheckResponse.builder().batches(List.copyOf(batches)).build();
    }

    public BatchRetentionReviewResponse.Item toRetentionItem(RetentionReviewEntry entry, SavedBatch batch, int ticketCount) {
        var summary = toSummary(batch, batch.getGameMode(), ticketCount);
        return BatchRetentionReviewResponse.Item.builder()
                .batchId(summary.batchId()).batchName(summary.batchName()).gameName(summary.gameName())
                .ticketCount(summary.ticketCount()).createdAt(batch.getCreatedAt())
                .deletionDeadline(entry.getDeletionDeadline())
                .error(entry.getErrorMessage() == null ? null : RetentionErrorResponse.builder()
                        .batchId(entry.getBatchId()).batchName(entry.getBatchName()).action(entry.getRequestedAction())
                        .message(entry.getErrorMessage()).retryable(entry.isRetryable()).build())
                .build();
    }

    public BatchRetentionReviewResponse toRetentionReviewResponse(String reviewId,
            List<BatchRetentionReviewResponse.Item> items, long total, boolean hasNext,
            BatchRetentionReviewResponse.Cursor cursor, java.time.ZoneId zone) {
        String message;
        var deadlines = items.stream().map(BatchRetentionReviewResponse.Item::deletionDeadline).distinct().toList();
        if (items.isEmpty()) message = total == 0 ? "No batches remain in this deletion review." : "No batches on this page.";
        else if (deadlines.size() == 1 && deadlines.get(0) != null) {
            String date = java.time.format.DateTimeFormatter.ofPattern("MMMM d, uuuu 'at' h:mm a z", Locale.US)
                    .withZone(zone).format(deadlines.get(0));
            message = items.size() + (items.size() == 1 ? " batch is" : " batches are") + " scheduled for deletion on " + date + ".";
        } else message = total + " batches are awaiting deletion. Review each batch's deadline.";
        return BatchRetentionReviewResponse.builder().reviewId(reviewId).message(message)
                .items(List.copyOf(items)).totalItems(total).hasNext(hasNext).nextCursor(cursor).build();
    }

    public BatchRetentionConfirmationResponse toRetentionConfirmationResponse(String reviewId,
            List<String> kept, List<String> deleted, List<RetentionErrorResponse> errors) {
        String message = kept.size() + (kept.size() == 1 ? " batch kept, " : " batches kept, ") + deleted.size() + " deleted, and "
                + errors.size() + " could not be processed.";
        return BatchRetentionConfirmationResponse.builder().reviewId(reviewId).message(message)
                .keptBatchNames(List.copyOf(kept)).deletedBatchNames(List.copyOf(deleted))
                .errors(List.copyOf(errors)).build();
    }

    private List<Integer> toNumbers(Ticket ticket, PoolType pool) {
        return ticket.getPicks().stream().filter(pick -> pick.getPoolType() == pool)
                .sorted(Comparator.comparing(TicketPick::getPosition))
                .map(TicketPick::getNumberValue).toList();
    }

    private List<CheckFailureResponse> toCheckFailures(SavedBatch batch) {
        return batch.getFailures().stream().map(this::toCheckFailureResponse).toList();
    }

    public com.lotteryapp.lottery.dto.common.MessageResponse toDeleteResponse(String batchName) {
        return com.lotteryapp.lottery.dto.common.MessageResponse.builder()
                .message(batchName + " was deleted.")
                .build();
    }

    public BatchRetentionUpdateResponse toRetentionUpdateResponse(SavedBatch batch, boolean changed) {
        boolean keep = Boolean.TRUE.equals(batch.getKeepForever());
        String message;
        if (keep) {
            message = batch.getName() + (changed ? " will be kept forever." : " is already marked Keep Forever.");
        } else if (batch.getExpiresAt() == null) {
            message = batch.getName() + " is not marked Keep Forever, but has no deletion-review date configured.";
        } else {
            String date = java.time.format.DateTimeFormatter.ISO_INSTANT.format(batch.getExpiresAt());
            message = batch.getName() + (changed ? " is scheduled for deletion review on " : " is already scheduled for deletion review on ") + date + ".";
        }
        return BatchRetentionUpdateResponse.builder()
                .message(message)
                .keepForever(keep)
                .expiresAt(batch.getExpiresAt())
                .build();
    }

    public BatchScheduleUpdateResponse toScheduleUpdateResponse(SavedBatch batch, boolean changed, String slotLabel) {
        String date = batch.getAssignedDrawDate().format(java.time.format.DateTimeFormatter.ofPattern("MMMM d, uuuu", Locale.US));
        String session = slotLabel == null || slotLabel.isBlank() ? "" : " (" + slotLabel + ")";
        String message = batch.getName() + (changed ? " is now scheduled for " : " is already scheduled for ") + date + session + ".";
        return BatchScheduleUpdateResponse.builder()
                .message(message)
                .assignedDrawDate(batch.getAssignedDrawDate())
                .assignedDrawAt(batch.getAssignedDrawAt())
                .drawSlot(batch.getDrawSlot())
                .build();
    }

    public CheckFailureResponse toCheckFailureResponse(BatchCheckFailure failure) {
        return new CheckFailureResponse(failure.getTicketId(), failure.getErrorCode(), failure.getMessage(), failure.isRetryable());
    }

    public BatchInboxResponse toInboxResponse(boolean notificationPending,
            com.lotteryapp.lottery.dto.common.ListResponse<BatchListItemResponse> batches) {
        return BatchInboxResponse.builder()
                .notificationPending(notificationPending)
                .batches(batches)
                .build();
    }

    public <T> com.lotteryapp.lottery.dto.common.ListResponse<T> toListResponse(org.springframework.data.domain.Page<T> page) {
        return com.lotteryapp.lottery.dto.common.ListResponse.<T>builder()
                .items(page.getContent())
                .totalItems(page.getTotalElements())
                .totalPages(page.getTotalPages())
                .hasNext(page.hasNext())
                .build();
    }
}
