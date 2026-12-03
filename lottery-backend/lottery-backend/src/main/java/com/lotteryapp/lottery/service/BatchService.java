package com.lotteryapp.lottery.service;

import com.lotteryapp.common.exception.BadRequestException;
import com.lotteryapp.common.exception.NotFoundException;
import com.lotteryapp.lottery.domain.batch.*;
import com.lotteryapp.lottery.domain.gamemode.GameMode;
import com.lotteryapp.lottery.domain.gamemode.RulesDefinition;
import com.lotteryapp.lottery.domain.batch.generator.TicketGenerationRules;
import com.lotteryapp.lottery.dto.batch.request.*;
import com.lotteryapp.lottery.dto.batch.response.*;
import com.lotteryapp.lottery.repository.SavedBatchRepository;
import com.lotteryapp.lottery.repository.TicketRepository;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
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
    private final ObjectMapper objectMapper = new ObjectMapper();

    private final BatchCheckerService batchCheckerService;
    private final RuleChangeService ruleChangeService;
    private final TicketSelectionService ticketSelections;
    private final DrawScheduleService schedules;
    private final tools.jackson.databind.json.JsonMapper choicesMapper = tools.jackson.databind.json.JsonMapper.builder().build();

    @Transactional
    public SavedBatchResponse saveBatch(SaveBatchRequest request) {
        if (request == null) throw new BadRequestException("Request is required.");
        if (request.gameModeId() == null) throw new BadRequestException("gameModeId is required.");
        if (request.specResults() == null || request.specResults().isEmpty()) {
            throw new BadRequestException("specResults is required.");
        }

        GameMode gameMode = ruleChangeService.activateDueForGame(request.gameModeId());
        gameMode.requireAvailable();
        if (gameMode.getRules() == null) throw new BadRequestException("Active rules are required before saving tickets");
        TicketGenerationRules.validate(gameMode.getRules());
        if (request.formatVersion() != null && request.formatVersion() != gameMode.getFormatVersion())
            throw new BadRequestException("Rules changed after this preview; generate a new batch", "GENERATION_CONTEXT_CHANGED", null);

        Instant now = Instant.now();
        String name = buildBatchName(gameMode, now);

        SavedBatch batch = SavedBatch.builder()
                .gameMode(gameMode)
                .name(name)
                .createdAt(now)
                .keepForever(Boolean.TRUE.equals(request.keepForever()))
                .checked(false)
                .drawSlot(schedules.resolveSlot(gameMode, request.drawSlot()))
                .originalRulesJson(choicesMapper.writeValueAsString(RulesDefinition.from(gameMode.getRules()).validated()))
                .build();

        // expiresAt is managed by SavedBatch @PrePersist (and keepForever rule)
        // but we will enforce keepForever behavior here too:
        if (Boolean.TRUE.equals(batch.getKeepForever())) {
            batch.setExpiresAt(null);
        }

        // Build Tickets from specResults
        int specNumber = 1;
        int totalTickets = 0;
        for (SavedSpecResultRequest spec : request.specResults()) {
            if (spec == null) throw new BadRequestException("Saved specs cannot be null");
            var selection = ticketSelections.resolve(gameMode, spec.whiteGroupId(), spec.redGroupId(),
                    spec.mainCombinationId(), spec.bonusCombinationId());

            if (spec.tickets() == null || spec.tickets().isEmpty()) {
                throw new BadRequestException("Spec " + specNumber + " must include tickets.");
            }
            if (spec.ticketCount() != null && spec.ticketCount() != spec.tickets().size())
                throw new BadRequestException("ticketCount must match the number of supplied tickets");
            totalTickets += spec.tickets().size();
            if (totalTickets > 1000) throw new BadRequestException("A saved batch may contain at most 1000 tickets");
            Set<Integer> ticketNumbers = new HashSet<>();

            for (SavedTicketRequest t : spec.tickets()) {
                if (t == null || t.ticketNumber() == null || t.ticketNumber() < 1
                        || !ticketNumbers.add(t.ticketNumber()) || t.picks() == null)
                    throw new BadRequestException("Each ticket requires a unique positive ticketNumber and picks");
                com.lotteryapp.lottery.domain.gamemode.PlayType playType;
                try {
                    TicketGenerationRules.validatePicks(gameMode.getRules(), t.picks().white(), t.picks().red());
                    playType = TicketGenerationRules.savedPlayType(gameMode.getRules(), t.playType());
                } catch (IllegalArgumentException error) { throw new BadRequestException(error.getMessage()); }
                boolean exclude = Boolean.TRUE.equals(spec.excludeLastDrawNumbers());
                Ticket ticket = Ticket.builder()
                        .savedBatch(batch)
                        .specNumber(specNumber)
                        .ticketNumber(t.ticketNumber())
                        .excludeLastDrawNumbers(exclude)
                        .whiteGroup(selection.white())
                        .redGroup(selection.red())
                        .mainCombination(selection.main())
                        .bonusCombination(selection.bonus())
                        .playType(playType)
                        .originalGenerationChoicesJson(choicesMapper.writeValueAsString(ticketSelections.snapshot(selection, exclude, playType)))
                        .build();

                // Picks
                List<TicketPick> picks = new ArrayList<>();

                int pos = 1;
                for (Integer n : safeList(t.picks().white())) {
                    picks.add(TicketPick.builder()
                            .ticket(ticket)
                            .poolType(com.lotteryapp.lottery.domain.numbers.PoolType.WHITE)
                            .position(pos++)
                            .numberValue(n)
                            .build());
                }

                pos = 1;
                for (Integer n : safeList(t.picks().red())) {
                    picks.add(TicketPick.builder()
                            .ticket(ticket)
                            .poolType(com.lotteryapp.lottery.domain.numbers.PoolType.RED)
                            .position(pos++)
                            .numberValue(n)
                            .build());
                }

                ticket.setPicks(picks);
                batch.getTickets().add(ticket);
            }

            specNumber++;
        }

        SavedBatch saved = savedBatchRepository.save(batch);
        return toSavedBatchResponse(saved, true);
    }

    @Transactional
    public Page<SavedBatchResponse> listBatches(ListBatchesRequest request) {
        if (request == null) throw new BadRequestException("Request is required.");
        if (request.gameModeId() == null) throw new BadRequestException("gameModeId is required.");
        ruleChangeService.activateDueForGame(request.gameModeId());

        int page = Math.max(0, request.page());
        int size = Math.max(1, request.size());

        Pageable pageable = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdAt"));
        Page<SavedBatch> batches = savedBatchRepository.findByGameMode_Id(request.gameModeId(), pageable);

        // list view: include checkRecords, omit tickets (heavy)
        return batches.map(b -> toSavedBatchResponse(b, false));
    }

    @Transactional
    public SavedBatchResponse getBatchDetail(GetBatchDetailRequest request) {
        if (request == null) throw new BadRequestException("Request is required.");
        if (request.batchId() == null) throw new BadRequestException("batchId is required.");

        SavedBatch batch = savedBatchRepository.findById(request.batchId())
                .orElseThrow(() -> new NotFoundException("SavedBatch not found: " + request.batchId()));
        ruleChangeService.activateDueForGame(batch.getGameMode().getId());

        // detail view: include tickets + records
        return toSavedBatchResponse(batch, true);
    }

    @Transactional
    public void deleteBatch(DeleteBatchRequest request) {
        if (request == null) throw new BadRequestException("Request is required.");
        if (request.batchId() == null) throw new BadRequestException("batchId is required.");

        SavedBatch batch = savedBatchRepository.findById(request.batchId())
                .orElseThrow(() -> new NotFoundException("SavedBatch not found: " + request.batchId()));

        savedBatchRepository.delete(batch);
    }

    @Transactional
    public SavedBatchResponse updateKeepForever(UpdateKeepForeverRequest request) {
        if (request == null) throw new BadRequestException("Request is required.");
        if (request.batchId() == null) throw new BadRequestException("batchId is required.");
        if (request.keepForever() == null) throw new BadRequestException("keepForever is required.");

        SavedBatch batch = savedBatchRepository.findById(request.batchId())
                .orElseThrow(() -> new NotFoundException("SavedBatch not found: " + request.batchId()));

        boolean keep = Boolean.TRUE.equals(request.keepForever());
        batch.setKeepForever(keep);

        if (keep) {
            batch.setExpiresAt(null);
        } else {
            Instant created = batch.getCreatedAt() == null ? Instant.now() : batch.getCreatedAt();
            batch.setExpiresAt(OffsetDateTime.ofInstant(created, ZoneOffset.UTC).plusMonths(12).toInstant());
        }

        SavedBatch saved = savedBatchRepository.save(batch);
        return toSavedBatchResponse(saved, false);
    }

    @Transactional
    public BatchCheckResponse checkBatch(BatchCheckRequest request) {
        return batchCheckerService.checkBatch(request);
    }

    private String buildBatchName(GameMode gameMode, Instant createdAt) {
        String gm = (gameMode.getDisplayName() == null || gameMode.getDisplayName().isBlank())
                ? "Batch"
                : gameMode.getDisplayName().trim();

        String ts = LocalDateTime.ofInstant(createdAt, CHICAGO).format(NAME_FMT);
        return gm + " " + ts;
    }

    private <T> List<T> safeList(List<T> in) {
        return in == null ? List.of() : in;
    }

    private SavedBatchResponse toSavedBatchResponse(SavedBatch batch, boolean includeTickets) {
        List<BatchCheckRecordResponse> records = new ArrayList<>();
        if (batch.getCheckRecords() != null) {
            for (BatchCheckRecord r : batch.getCheckRecords()) {
                records.add(toRecordResponse(r));
            }
        }

        List<TicketResponse> tickets = null;
        if (includeTickets) {
            tickets = new ArrayList<>();
            List<Ticket> loaded = (batch.getTickets() != null) ? batch.getTickets()
                    : ticketRepository.findBySavedBatch_IdOrderBySpecNumberAscTicketNumberAsc(batch.getId());

            for (Ticket t : loaded) {
                tickets.add(toTicketResponse(t));
            }
        }

        return new SavedBatchResponse(
                batch.getId(),
                batch.getGameMode() == null ? null : batch.getGameMode().getId(),
                batch.getName(),
                batch.getCreatedAt(),
                batch.getKeepForever(),
                batch.getExpiresAt(),
                batch.getChecked(),
                batch.getStatus() == null ? null : batch.getStatus().name(),
                tickets,
                records,
                batch.getInvalidReason(), batch.getDrawSlot(), batch.getOriginalRulesJson()
        );
    }

    private TicketResponse toTicketResponse(Ticket t) {
        List<TicketPickResponse> picks = new ArrayList<>();
        if (t.getPicks() != null) {
            for (TicketPick p : t.getPicks()) {
                picks.add(new TicketPickResponse(
                        p.getPoolType() == null ? null : p.getPoolType().name(),
                        p.getPosition(),
                        p.getNumberValue()
                ));
            }
        }

        return new TicketResponse(
                t.getId(),
                t.getSpecNumber(),
                t.getTicketNumber(),
                t.getExcludeLastDrawNumbers(),
                t.getWhiteGroup() == null ? null : t.getWhiteGroup().getId(),
                t.getRedGroup() == null ? null : t.getRedGroup().getId(),
                picks, t.getPlayType(), t.getOriginalGenerationChoicesJson(),
                t.getMainCombination() == null ? null : t.getMainCombination().getId(),
                t.getBonusCombination() == null ? null : t.getBonusCombination().getId()
        );
    }

    private BatchCheckRecordResponse toRecordResponse(BatchCheckRecord r) {
        Map<Integer, Double> whiteHitPct = new LinkedHashMap<>();
        try {
            if (r.getWhiteHitPctJson() != null && !r.getWhiteHitPctJson().isBlank()) {
                whiteHitPct = objectMapper.readValue(r.getWhiteHitPctJson(), new TypeReference<Map<Integer, Double>>() {});
            }
        } catch (Exception ignored) {
            // if JSON parsing fails, return empty map
        }

        return new BatchCheckRecordResponse(
                r.getId(),
                r.getDrawDate(),
                r.getSpecNumber(),
                r.getWhiteGroupId(),
                r.getRedGroupId(),
                r.getPctAnyHit(),
                r.getPctRedHit(),
                whiteHitPct
        );
    }
}
