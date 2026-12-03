package com.lotteryapp.lottery.service;

import com.lotteryapp.common.exception.*;
import com.lotteryapp.lottery.domain.batch.*;
import com.lotteryapp.lottery.domain.draw.*;
import com.lotteryapp.lottery.dto.batch.request.*;
import com.lotteryapp.lottery.dto.batch.response.*;
import com.lotteryapp.lottery.repository.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.time.*;
import java.util.*;

@Service @RequiredArgsConstructor
public class BatchCheckerService {
    private final SavedBatchRepository batches;
    private final DrawResultRepository draws;
    private final TicketRepository tickets;
    private final DrawConflictRepository conflicts;
    private final RuleChangeService rules;
    private final BatchInboxService inbox;
    private final BatchAssignmentService assignments;
    private final RulesReadinessService readiness;
    private final PlatformTransactionManager transactions;
    private final TicketWinEvaluator evaluator = new TicketWinEvaluator();

    public BatchCheckResponse checkBatch(BatchCheckRequest request) {
        try {
            return new TransactionTemplate(transactions).execute(tx -> checkLocked(request));
        } catch (RuntimeException error) {
            var failure = error(null, error);
            boolean persisted = false;
            if (failure.retryable()) {
                try {
                    Boolean saved = new TransactionTemplate(transactions).execute(tx -> {
                        var batch = locked(request.batchId());
                        inbox.reconcile(batch);
                        if (batch.getAssignedDrawDate() == null || assignments.dueAt(batch).isAfter(Instant.now())
                                || batch.isInvalidRulesChanged() || batch.isGameRemoved() || batch.isMergeConflict()
                                || batch.hasAssignedAttempt() && !Boolean.TRUE.equals(request.retry())
                                || request.drawDate() != null && !request.drawDate().equals(batch.getAssignedDrawDate())
                                || request.drawSlot() != null && !request.drawSlot().equalsIgnoreCase(batch.getDrawSlot())) return false;
                        batch.getFailures().clear(); addFailure(batch, failure);
                        complete(batch, BatchStatus.CHECK_FAILED);
                        return true;
                    });
                    persisted = Boolean.TRUE.equals(saved);
                } catch (RuntimeException unavailable) { /* A database outage cannot be persisted until storage recovers. */ }
            }
            return new BatchCheckResponse(request.batchId(), request.drawDate(), request.drawSlot(), request.drawDate() == null,
                    "CHECK_FAILED", 0, 0, 0, persisted, null, false, null, List.of(), List.of(failure));
        }
    }

    public BulkBatchCheckResponse checkMany(BulkBatchCheckRequest request) {
        var ids = new LinkedHashSet<>(request.batchIds());
        List<BatchCheckResponse> results = new ArrayList<>();
        for (Long id : ids) results.add(checkBatch(new BatchCheckRequest(id, null, null, request.retry())));
        return new BulkBatchCheckResponse(results.size(),
                (int) results.stream().filter(r -> r.status().equals("CHECKED")).count(),
                (int) results.stream().filter(r -> r.status().equals("PARTIALLY_CHECKED")).count(),
                (int) results.stream().filter(r -> !r.status().equals("CHECKED") && !r.status().equals("PARTIALLY_CHECKED")).count(),
                results.stream().mapToInt(BatchCheckResponse::successfulTickets).sum(),
                results.stream().mapToInt(BatchCheckResponse::failedTickets).sum(), List.copyOf(results));
    }

    private SavedBatch locked(Long id) {
        Long game = batches.gameIdForBatch(id).orElseThrow(() -> new NotFoundException("Batch not found"));
        rules.activateDueForGame(game);
        return batches.findLockedById(id).orElseThrow(() -> new NotFoundException("Batch not found"));
    }

    private BatchCheckResponse checkLocked(BatchCheckRequest request) {
        var batch = locked(request.batchId());
        inbox.reconcile(batch);
        var game = batch.getGameMode();
        game.requireAvailable();
        if (batch.isInvalidRulesChanged() || batch.isGameRemoved() || batch.isMergeConflict())
            throw new BadRequestException("This batch is invalid: " + batch.getStatus());
        if (batch.getAssignedDrawDate() == null) throw new BadRequestException(batch.getAssignmentError());
        LocalDate date = request.drawDate() == null ? batch.getAssignedDrawDate() : request.drawDate();
        String slot = request.drawSlot() == null ? batch.getDrawSlot() : request.drawSlot().toUpperCase(Locale.ROOT);
        boolean assigned = date.equals(batch.getAssignedDrawDate()) && slot.equals(batch.getDrawSlot());
        if (!assigned && !batch.hasAssignedAttempt()) throw new BadRequestException("Check the assigned drawing before an alternate preview");
        if (Boolean.TRUE.equals(request.retry()) && !assigned) throw new BadRequestException("Retry applies only to the assigned drawing");
        var scheduled = assigned
                ? new DrawScheduleService.ScheduledDraw(date, slot, slot, null, batch.getAssignedDrawTimeZoneId(), batch.getAssignedDrawAt())
                : assignments.on(game, slot, date);
        if (!assigned && (date.isBefore(batch.getCreatedAt().atZone(RuleChangeService.zoneFor(game)).toLocalDate())
                || scheduled.drawAt() != null && !scheduled.drawAt().isAfter(batch.getCreatedAt())))
            throw new BadRequestException("Alternate drawing must be after this batch was created");
        if (game.getRules() != null && game.getRules().getFormatStartDate() != null && date.isBefore(game.getRules().getFormatStartDate()))
            throw new BadRequestException("Drawing predates the current format");
        var draw = draws.findByGameModeIdAndDrawDateAndDrawSlot(game.getId(), date, slot)
                .orElseThrow(() -> new BadRequestException("Results are not yet available for this drawing"));
        if (draw.getFormatVersion() != game.getFormatVersion() || !Objects.equals(batch.getAssignedFormatVersion(), game.getFormatVersion()))
            throw new BadRequestException("Batch and drawing formats are incompatible");
        if (assigned && assignments.dueAt(batch).isAfter(Instant.now()))
            throw new BadRequestException("The assigned drawing has not occurred");
        if (!assigned && !assignments.hasOccurred(scheduled))
            throw new BadRequestException("Drawing has not occurred");
        boolean previouslyAttempted = batch.hasAssignedAttempt();
        if (assigned && previouslyAttempted && batch.getCheckStatus() != BatchStatus.CHECKED && !Boolean.TRUE.equals(request.retry()))
            throw new BadRequestException("Use Retry for a previously failed assigned check");
        if (Boolean.TRUE.equals(request.retry()) && !canRetry(batch))
            throw new BadRequestException("This batch has no failure that can currently be retried");
        boolean updateAssigned = assigned && (!previouslyAttempted || Boolean.TRUE.equals(request.retry()));
        var ready = readiness.inspect(game.getRules());
        var savedTickets = tickets.findCheckTickets(batch.getId());
        draw.getPicks().size();
        List<TicketCheckResponse> results = new ArrayList<>();
        List<CheckFailureResponse> errors = new ArrayList<>();
        if (updateAssigned) batch.getFailures().clear();
        for (var ticket : savedTickets) {
            try {
                if (!ready.checkingReady()) throw new CheckProblem("WINNING_UNAVAILABLE",
                        "Winning unavailable. Update this game's rules: " + String.join("; ", ready.checkingIssues()), false);
                var value = evaluator.evaluate(ticket, draw, game.getRules());
                results.add(new TicketCheckResponse(ticket.getId(), ticket.getSpecNumber(), ticket.getTicketNumber(),
                        value.won() ? "Won" : null, value.mainMatches(), value.bonusMatches(), null));
            } catch (RuntimeException problem) {
                var failure = error(ticket.getId(), problem); errors.add(failure);
                results.add(new TicketCheckResponse(ticket.getId(), ticket.getSpecNumber(), ticket.getTicketNumber(), null, null, null, failure));
                if (updateAssigned) addFailure(batch, failure);
            }
        }
        if (results.isEmpty()) {
            var failure = new CheckFailureResponse(null, "INVALID_BATCH", "The batch has no tickets", false);
            errors.add(failure); if (updateAssigned) addFailure(batch, failure);
        }
        int failed = (int) results.stream().filter(r -> r.error() != null).count();
        int succeeded = results.size() - failed;
        BatchStatus outcome = succeeded == results.size() && !results.isEmpty() ? BatchStatus.CHECKED
                : succeeded > 0 ? BatchStatus.PARTIALLY_CHECKED : BatchStatus.CHECK_FAILED;
        if (updateAssigned) complete(batch, outcome);
        boolean conflict = conflicts.findByDrawResultId(draw.getId()).isPresent();
        return new BatchCheckResponse(batch.getId(), date, slot, assigned, outcome.name(), results.size(), succeeded, failed,
                updateAssigned, draw.getOrigin().name(), conflict, game.getPrizeReferenceUrl(), List.copyOf(results), List.copyOf(errors));
    }

    public EligibleBatchDrawsResponse eligibleDraws(GetEligibleBatchDrawsRequest request) {
        return new TransactionTemplate(transactions).execute(tx -> {
            var batch = locked(request.batchId());
            inbox.reconcile(batch);
            var game = batch.getGameMode();
            int page = request.page() == null ? 0 : request.page();
            int size = request.size() == null ? 5 : request.size();
            LocalDate start = batch.getCreatedAt().atZone(RuleChangeService.zoneFor(game)).toLocalDate();
            if (game.getRules() != null && game.getRules().getFormatStartDate() != null && start.isBefore(game.getRules().getFormatStartDate()))
                start = game.getRules().getFormatStartDate();
            var rows = draws.eligibleBatchDraws(game.getId(), game.getFormatVersion(), start,
                    LocalDate.now(RuleChangeService.zoneFor(game)), org.springframework.data.domain.PageRequest.of(page, size));
            List<EligibleBatchDrawsResponse.DrawOption> options = new ArrayList<>();
            for (var draw : rows) {
                try {
                    boolean assigned = draw.getDrawDate().equals(batch.getAssignedDrawDate()) && draw.getDrawSlot().equals(batch.getDrawSlot());
                    var scheduled = assignments.on(game, draw.getDrawSlot(), draw.getDrawDate());
                    if (!assignments.hasOccurred(scheduled) || !assigned && (scheduled.drawAt() == null
                            ? !draw.getDrawDate().isAfter(batch.getCreatedAt().atZone(RuleChangeService.zoneFor(game)).toLocalDate())
                            : !scheduled.drawAt().isAfter(batch.getCreatedAt()))) continue;
                    options.add(new EligibleBatchDrawsResponse.DrawOption(draw.getDrawDate(), draw.getDrawSlot(), scheduled.drawAt(), assigned));
                } catch (BadRequestException invalidCalendar) { /* An unknown slot is not an eligible preview. */ }
            }
            boolean compatible = !batch.isInvalidRulesChanged() && !batch.isGameRemoved() && !batch.isMergeConflict();
            return new EligibleBatchDrawsResponse(batch.getId(), batch.getAssignedDrawDate(), batch.getDrawSlot(),
                    compatible && batch.hasAssignedAttempt(), page, rows.hasNext(), List.copyOf(options));
        });
    }

    public boolean canRetry(SavedBatch batch) {
        if (!batch.hasAssignedAttempt() || batch.getFailures().isEmpty() || batch.isInvalidRulesChanged()
                || batch.isGameRemoved() || batch.isMergeConflict()) return false;
        var ready = readiness.inspect(batch.getGameMode().getRules());
        if (batch.getFailures().stream().anyMatch(f -> f.isRetryable()
                || f.getErrorCode().equals("WINNING_UNAVAILABLE") && ready.checkingReady())) return true;
        if (ready.checkingReady() && batch.getFailures().stream().anyMatch(f -> f.getErrorCode().equals("DRAW_RESULT_INVALID"))) {
            var draw = draws.findByGameModeIdAndDrawDateAndDrawSlot(batch.getGameMode().getId(), batch.getAssignedDrawDate(), batch.getDrawSlot()).orElse(null);
            if (draw != null && Objects.equals(batch.getAssignedFormatVersion(), draw.getFormatVersion())) {
                try { evaluator.validateDraw(draw, batch.getGameMode().getRules()); return true; }
                catch (IllegalArgumentException invalid) { return false; }
            }
        }
        return false;
    }

    private void complete(SavedBatch batch, BatchStatus status) {
        batch.setCheckStatus(status); batch.setChecked(true); batch.setLastActivityAt(Instant.now());
    }
    private void addFailure(SavedBatch batch, CheckFailureResponse value) {
        var failure = new BatchCheckFailure(); failure.setSavedBatch(batch); failure.setTicketId(value.ticketId());
        failure.setErrorCode(value.errorCode()); failure.setMessage(shortMessage(value.message())); failure.setRetryable(value.retryable());
        batch.getFailures().add(failure);
    }
    private CheckFailureResponse error(Long ticketId, RuntimeException error) {
        if (error instanceof CheckProblem problem) return new CheckFailureResponse(ticketId, problem.code, problem.getMessage(), problem.retryable);
        if (error instanceof TicketWinEvaluator.InvalidDrawException)
            return new CheckFailureResponse(ticketId, "DRAW_RESULT_INVALID", shortMessage(error.getMessage()), false);
        if (error instanceof IllegalArgumentException) return new CheckFailureResponse(ticketId, "INVALID_TICKET", shortMessage(error.getMessage()), false);
        boolean temporary = false;
        for (Throwable cause = error; cause != null; cause = cause.getCause())
            if (cause instanceof org.springframework.dao.TransientDataAccessException
                    || cause instanceof org.springframework.dao.DataAccessResourceFailureException
                    || cause instanceof org.springframework.transaction.CannotCreateTransactionException
                    || cause instanceof java.io.IOException || cause instanceof java.sql.SQLTransientException
                    || cause instanceof java.sql.SQLRecoverableException) temporary = true;
        return new CheckFailureResponse(ticketId, temporary ? "TEMPORARY_CHECK_FAILURE" : "CHECK_UNAVAILABLE",
                temporary ? "Temporary storage or connection failure; retry when available." : shortMessage(error.getMessage()), temporary);
    }
    private String shortMessage(String value) {
        if (value == null || value.isBlank()) return "Check could not complete";
        return value.substring(0, Math.min(2000, value.length()));
    }
    private static class CheckProblem extends RuntimeException {
        final String code; final boolean retryable;
        CheckProblem(String code, String message, boolean retryable) { super(message); this.code = code; this.retryable = retryable; }
    }
}
