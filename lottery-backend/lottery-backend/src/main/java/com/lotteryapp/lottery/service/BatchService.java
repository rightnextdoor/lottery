package com.lotteryapp.lottery.service;

import com.lotteryapp.common.exception.BadRequestException;
import com.lotteryapp.common.exception.NotFoundException;
import com.lotteryapp.lottery.domain.batch.*;
import com.lotteryapp.lottery.domain.gamemode.GameMode;
import com.lotteryapp.lottery.domain.batch.generator.TicketGenerationRules;
import com.lotteryapp.lottery.dto.batch.request.*;
import com.lotteryapp.lottery.dto.batch.response.*;
import com.lotteryapp.lottery.repository.SavedBatchRepository;
import com.lotteryapp.lottery.repository.TicketRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

@Service
@RequiredArgsConstructor
public class BatchService {

    private static final ZoneId CHICAGO = ZoneId.of("America/Chicago");
    private static final DateTimeFormatter NAME_FMT = DateTimeFormatter.ofPattern("MM-dd-yyyy h:mm a");

    private final SavedBatchRepository savedBatchRepository;
    private final TicketRepository ticketRepository;
    private final BatchAssignmentService assignments;
    private final BatchInboxService inbox;
    private final LegacyBatchCheckCleanupService legacy;
    private final org.springframework.transaction.PlatformTransactionManager transactions;

    private final BatchCheckerService batchCheckerService;
    private final RuleChangeService ruleChangeService;
    private final com.lotteryapp.lottery.mapper.BatchMapper batchMapper;
    private final com.lotteryapp.lottery.repository.PartialTicketWriter ticketWriter;
    private final jakarta.validation.Validator validator;
    private final DrawScheduleService schedules;
    private final tools.jackson.databind.json.JsonMapper choicesMapper = tools.jackson.databind.json.JsonMapper.builder().build();

    @Transactional
    public SaveBatchResponse saveBatch(SaveBatchRequest request) {
        if (request == null || request.gameModeId() == null || request.formatVersion() == null)
            throw new BadRequestException("gameModeId and formatVersion are required");
        if (request.specResults() == null || request.specResults().isEmpty() || request.specResults().size() > 100)
            throw new BadRequestException("Provide between 1 and 100 ticket specs");
        Set<Integer> specNumbers = new HashSet<>();
        int requested = 0;
        for (var spec : request.specResults()) {
            if (spec == null || spec.specNumber() == null || spec.specNumber() < 1 || !specNumbers.add(spec.specNumber()))
                throw new BadRequestException("Each spec requires a unique positive specNumber");
            if (spec.tickets() == null || spec.tickets().isEmpty())
                throw new BadRequestException("Spec " + spec.specNumber() + " must contain tickets");
            requested += spec.tickets().size();
            if (requested > 1000) throw new BadRequestException("A save request may contain at most 1000 tickets");
        }

        GameMode game = ruleChangeService.activateDueForGame(request.gameModeId());
        game.requireAvailable();
        if (game.getRules() == null) throw new BadRequestException("Active rules are required before saving tickets");
        try { TicketGenerationRules.validate(game.getRules()); }
        catch (IllegalArgumentException error) { throw new BadRequestException(error.getMessage()); }
        if (request.formatVersion() != game.getFormatVersion())
            throw new BadRequestException("Rules changed after this preview; generate a new batch", "GENERATION_CONTEXT_CHANGED", null);

        Instant now = Instant.now();
        SavedBatch batch = batchMapper.toEntity(request, game, buildBatchName(game, now),
                schedules.resolveSlot(game, request.drawSlot()),
                choicesMapper.writeValueAsString(TicketGenerationRules.definition(game.getRules()).validated()), now);
        assignments.assignNew(batch, request.assignedDrawDate());
        List<SaveTicketFailureResponse> failures = new ArrayList<>();
        List<Ticket> accepted = new ArrayList<>();
        for (var spec : request.specResults()) {
            Set<Integer> ticketNumbers = new HashSet<>();
            for (var ticket : spec.tickets()) {
                Integer number = ticket == null ? null : ticket.ticketNumber();
                try {
                    if (ticket == null) throw new IllegalArgumentException("Ticket is missing");
                    String violations = validator.validate(ticket).stream()
                            .map(issue -> issue.getPropertyPath() + ": " + issue.getMessage()).sorted().collect(java.util.stream.Collectors.joining("; "));
                    if (!violations.isEmpty()) throw new IllegalArgumentException(violations);
                    if (!ticketNumbers.add(number)) throw new IllegalArgumentException("ticketNumber is duplicated within this spec");
                    TicketGenerationRules.validatePicks(game.getRules(), ticket.picks().white(), ticket.picks().red());
                    var type = TicketGenerationRules.savedPlayType(game.getRules(), ticket.playType());
                    accepted.add(batchMapper.toEntity(ticket, spec.specNumber(), batch, type));
                } catch (IllegalArgumentException error) {
                    failures.add(new SaveTicketFailureResponse(spec.specNumber(), number, "INVALID_TICKET", error.getMessage()));
                }
            }
        }
        if (accepted.isEmpty()) return batchMapper.toSaveResponse(null, game, requested, 0, failures);

        savedBatchRepository.saveAndFlush(batch);
        int saved = 0;
        for (var ticket : accepted) {
            try { ticketWriter.insert(ticket); saved++; }
            catch (org.springframework.dao.DataAccessException error) {
                String code = error instanceof org.springframework.dao.DataIntegrityViolationException ? "TICKET_SAVE_CONFLICT" : "TICKET_SAVE_FAILED";
                String reason = error instanceof org.springframework.dao.DataIntegrityViolationException
                        ? "Ticket data conflicts with a database constraint; this ticket was not created."
                        : "A database write failed; this ticket was not created.";
                failures.add(new SaveTicketFailureResponse(ticket.getSpecNumber(), ticket.getTicketNumber(), code, reason));
            }
        }
        if (saved == 0) {
            savedBatchRepository.delete(batch);
            savedBatchRepository.flush();
            return batchMapper.toSaveResponse(null, game, requested, 0, failures);
        }
        inbox.reconcile(batch);
        return batchMapper.toSaveResponse(batch, game, requested, saved, failures);
    }

    public com.lotteryapp.lottery.dto.common.ListResponse<BatchListItemResponse> listBatches(ListBatchesRequest request) {
        inbox.refresh();
        return new org.springframework.transaction.support.TransactionTemplate(transactions)
                .execute(tx -> mapBatchList(queryBatches(request, false)));
    }

    public BatchInboxResponse needsChecking(ListBatchesRequest request) {
        inbox.refresh();
        return new org.springframework.transaction.support.TransactionTemplate(transactions).execute(tx -> {
            var page = queryBatches(request, true);
            var response = mapBatchList(page);
            inbox.markSeen(page.getContent().stream().map(SavedBatch::getId).toList());
            return batchMapper.toInboxResponse(inbox.notificationState().notificationPending(), response);
        });
    }

    private com.lotteryapp.lottery.dto.common.ListResponse<BatchListItemResponse> mapBatchList(Page<SavedBatch> page) {
        Map<Long, Integer> counts = new HashMap<>();
        if (!page.isEmpty()) {
            var ids = page.getContent().stream().map(SavedBatch::getId).toList();
            ticketRepository.countForBatches(ids).forEach(row -> counts.put(row.getBatchId(), Math.toIntExact(row.getTicketCount())));
        }
        return batchMapper.toListResponse(page.map(batch -> batchMapper.toListItemResponse(
                batch, counts.getOrDefault(batch.getId(), 0), batchCheckerService.canRetry(batch))));
    }

    private Page<SavedBatch> queryBatches(ListBatchesRequest request, boolean needsChecking) {
        String property = request.sortBy() == null ? "lastActivityAt" : request.sortBy();
        if (!Set.of("lastActivityAt", "createdAt", "assignedDrawDate").contains(property))
            throw new BadRequestException("sortBy must be lastActivityAt, createdAt, or assignedDrawDate");
        Sort.Direction direction;
        try { direction = request.direction() == null ? Sort.Direction.DESC : Sort.Direction.fromString(request.direction()); }
        catch (IllegalArgumentException error) { throw new BadRequestException("direction must be ASC or DESC"); }
        var pageable = PageRequest.of(request.resolvedPage(), request.resolvedSize(),
                Sort.by(direction, property).and(Sort.by(Sort.Direction.DESC, "id")));
        org.springframework.data.jpa.domain.Specification<SavedBatch> filter = (root, query, builder) -> {
            List<jakarta.persistence.criteria.Predicate> predicates = new ArrayList<>();
            if (request.gameModeId() != null) predicates.add(builder.equal(root.get("gameMode").get("id"), request.gameModeId()));
            BatchStatus status = needsChecking ? BatchStatus.NEEDS_CHECKING : request.status();
            if (status == BatchStatus.GAME_REMOVED) predicates.add(builder.isTrue(root.get("gameRemoved")));
            else if (status == BatchStatus.MERGE_CONFLICT) {
                predicates.add(builder.isFalse(root.get("gameRemoved"))); predicates.add(builder.isTrue(root.get("mergeConflict")));
            } else if (status == BatchStatus.INVALID_RULES_CHANGED) {
                predicates.add(builder.isFalse(root.get("gameRemoved"))); predicates.add(builder.isFalse(root.get("mergeConflict")));
                predicates.add(builder.isTrue(root.get("invalidRulesChanged")));
            } else if (status != null) {
                predicates.add(builder.isFalse(root.get("gameRemoved"))); predicates.add(builder.isFalse(root.get("mergeConflict")));
                predicates.add(builder.isFalse(root.get("invalidRulesChanged"))); predicates.add(builder.equal(root.get("checkStatus"), status));
            }
            return builder.and(predicates.toArray(jakarta.persistence.criteria.Predicate[]::new));
        };
        return savedBatchRepository.findAll(filter, pageable);
    }

    @Transactional
    public BatchScheduleUpdateResponse updateScheduledDraw(UpdateScheduledDrawRequest request) {
        Long gameId = savedBatchRepository.gameIdForBatch(request.batchId()).orElseThrow(() -> new NotFoundException("Batch not found"));
        ruleChangeService.activateDueForGame(gameId);
        var batch = savedBatchRepository.findLockedById(request.batchId()).orElseThrow();
        if (batch.isInvalidRulesChanged() || batch.isGameRemoved() || batch.isMergeConflict())
            throw new BadRequestException("This batch is no longer valid");
        boolean changed = assignments.reschedule(batch, request.drawDate(), request.drawSlot());
        var slots = schedules.slots(batch.getGameMode());
        String label = slots.stream().filter(slot -> slot.slotKey().equals(batch.getDrawSlot()))
                .map(com.lotteryapp.lottery.dto.gamemode.DrawTimeSlotDto::label).findFirst().orElse(batch.getDrawSlot());
        return batchMapper.toScheduleUpdateResponse(batch, changed, slots.size() > 1 ? label : null);
    }

    @Transactional
    public BatchDetailResponse getBatchDetail(Long batchId) {
        if (batchId == null) throw new BadRequestException("id is required");
        SavedBatch batch = savedBatchRepository.findById(batchId)
                .orElseThrow(() -> new NotFoundException("SavedBatch not found: " + batchId));
        ruleChangeService.activateDueForGame(batch.getGameMode().getId());
        inbox.reconcile(batch);
        return batchMapper.toDetailResponse(batch);
    }

    @Transactional
    public com.lotteryapp.lottery.dto.common.MessageResponse deleteBatch(Long batchId) {
        if (batchId == null) throw new BadRequestException("id is required");
        SavedBatch batch = savedBatchRepository.findById(batchId)
                .orElseThrow(() -> new NotFoundException("SavedBatch not found: " + batchId));
        String batchName = batch.getName();
        legacy.deleteForBatch(batch.getId());
        savedBatchRepository.delete(batch);
        savedBatchRepository.flush();
        return batchMapper.toDeleteResponse(batchName);
    }

    @Transactional
    public BatchRetentionUpdateResponse updateKeepForever(UpdateKeepForeverRequest request) {
        if (request == null) throw new BadRequestException("Request is required.");
        if (request.batchId() == null) throw new BadRequestException("batchId is required.");
        if (request.keepForever() == null) throw new BadRequestException("keepForever is required.");

        SavedBatch batch = savedBatchRepository.findLockedById(request.batchId())
                .orElseThrow(() -> new NotFoundException("SavedBatch not found: " + request.batchId()));

        boolean keep = Boolean.TRUE.equals(request.keepForever());
        boolean changed = keep != Boolean.TRUE.equals(batch.getKeepForever());
        if (changed) {
            batch.setKeepForever(keep);
            batch.setExpiresAt(keep ? null : OffsetDateTime.ofInstant(Instant.now(), ZoneOffset.UTC).plusMonths(12).toInstant());
            batch.advanceRetentionRevision();
            savedBatchRepository.flush();
        }
        return batchMapper.toRetentionUpdateResponse(batch, changed);
    }

    private String buildBatchName(GameMode gameMode, Instant createdAt) {
        String gm = (gameMode.getDisplayName() == null || gameMode.getDisplayName().isBlank())
                ? "Batch"
                : gameMode.getDisplayName().trim();

        String ts = LocalDateTime.ofInstant(createdAt, CHICAGO).format(NAME_FMT);
        return gm + " " + ts;
    }

}
