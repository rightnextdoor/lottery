package com.lotteryapp.lottery.service;

import com.lotteryapp.lottery.dto.gamemode.DrawTimeSlotDto;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lotteryapp.common.exception.BadRequestException;
import com.lotteryapp.common.exception.NotFoundException;
import com.lotteryapp.lottery.application.numbers.NumberBallLifecycleService;
import com.lotteryapp.lottery.domain.draw.*;
import com.lotteryapp.lottery.domain.gamemode.DrawDay;
import com.lotteryapp.lottery.domain.gamemode.GameMode;
import com.lotteryapp.lottery.domain.gamemode.GameModeStatus;
import com.lotteryapp.lottery.domain.gamemode.GameScope;
import com.lotteryapp.lottery.domain.numbers.NumberBall;
import com.lotteryapp.lottery.dto.common.ApiResponse;
import com.lotteryapp.lottery.dto.common.PageResponse;
import com.lotteryapp.lottery.dto.draw.request.*;
import com.lotteryapp.lottery.dto.draw.response.*;
import com.lotteryapp.lottery.dto.gamemode.response.GameModeResponse;
import com.lotteryapp.lottery.ingestion.IngestionService;
import com.lotteryapp.lottery.ingestion.model.IngestedDraw;
import com.lotteryapp.lottery.repository.DrawConflictRepository;
import com.lotteryapp.lottery.repository.DrawResultRepository;
import com.lotteryapp.lottery.repository.GameModeRepository;
import jakarta.transaction.Transactional;
import org.springframework.data.domain.*;
import org.springframework.stereotype.Service;
import java.math.BigDecimal;

import java.time.*;
import java.util.*;
import java.util.stream.Collectors;

@Service
@Transactional
public class DrawService {

    private static final int LAST_DRAWS_COUNT = 5;
    private static final int SAFE_BACKFILL_MAX_DATES = 20;

    private final GameModeRepository gameModeRepository;
    private final DrawResultRepository drawResultRepository;
    private final DrawConflictRepository drawConflictRepository;
    private final IngestionService ingestionService;

    private final DrawScheduleService scheduleService;
    private final RuleChangeService changeService;
    private final jakarta.persistence.EntityManager entityManager;
    private final NumberBallService numberBallService;
    private final NumberBallLifecycleService numberBallLifecycleService;
    private final HistoryImportService historyImports;
    private final HistoryCoverageService historyCoverage;
    private final SynchronizationService synchronization;

    private final ObjectMapper objectMapper = new ObjectMapper();


    public DrawService(
            GameModeRepository gameModeRepository,
            DrawResultRepository drawResultRepository,
            DrawConflictRepository drawConflictRepository,
            IngestionService ingestionService,
            NumberBallService numberBallService,
            NumberBallLifecycleService numberBallLifecycleService,
            DrawScheduleService scheduleService,
            RuleChangeService changeService,
            jakarta.persistence.EntityManager entityManager,
            HistoryImportService historyImports, HistoryCoverageService historyCoverage, SynchronizationService synchronization
    ) {
        this.gameModeRepository = gameModeRepository;
        this.drawResultRepository = drawResultRepository;
        this.drawConflictRepository = drawConflictRepository;
        this.ingestionService = ingestionService;
        this.numberBallService = numberBallService;
        this.numberBallLifecycleService = numberBallLifecycleService;
        this.scheduleService = scheduleService;
        this.changeService = changeService;
        this.entityManager = entityManager;
        this.historyImports = historyImports; this.historyCoverage = historyCoverage;
        this.synchronization = synchronization;
    }

    @Transactional
    public ApiResponse<DrawBundleResponse> getLatest(GetLatestDrawRequest request) {
        var readiness = historyImports.readiness(request.getGameModeId(), null, null, request.getDrawSlot(), 1);
        GameMode mode = requireMode(request.getGameModeId());
        List<DrawResult> draws = storedDraws(mode, request.getDrawSlot());
        return ApiResponse.ok(draws.isEmpty() ? "Waiting for draw history" : "Latest draw loaded",
                DrawBundleResponse.builder().gameMode(toGameModeResponse(mode))
                        .draw(draws.isEmpty() ? null : toDrawResponse(draws.get(0))).build(), null,
                Map.of("history", readiness));
    }

    @Transactional
    public ApiResponse<DrawBundleResponse> getLast5(GetLastDrawsRequest request) {
        var readiness = historyImports.readiness(request.getGameModeId(), null, null, request.getDrawSlot(), LAST_DRAWS_COUNT);
        GameMode mode = requireMode(request.getGameModeId());
        List<DrawResponse> draws = storedDraws(mode, request.getDrawSlot()).stream()
                .limit(LAST_DRAWS_COUNT).map(this::toDrawResponse).toList();
        return ApiResponse.ok("Last draws loaded", DrawBundleResponse.builder()
                .gameMode(toGameModeResponse(mode)).draws(draws).build(), null, Map.of("history", readiness));
    }

    @Transactional
    public ApiResponse<DrawBundleResponse> getByDate(GetDrawByDateRequest request) {
        var readiness = historyImports.readiness(request.getGameModeId(), request.getDrawDate(), request.getDrawDate(),
                request.isAllTimeSlots() ? null : request.getDrawSlot(), 0);
        GameMode mode = requireMode(request.getGameModeId());
        if (mode.getRules() != null && mode.getRules().getFormatStartDate() != null
                && request.getDrawDate().isBefore(mode.getRules().getFormatStartDate()))
            throw new BadRequestException("Draw date precedes the active rule start date");
        var bundle = DrawBundleResponse.builder().gameMode(toGameModeResponse(mode));
        if (request.isAllTimeSlots()) {
            bundle.draws(drawResultRepository.findAllByGameModeIdAndDrawDateOrderByDrawTimeLocalAscDrawSlotAsc(
                    mode.getId(), request.getDrawDate()).stream()
                    .filter(draw -> draw.getFormatVersion() == mode.getFormatVersion()).map(this::toDrawResponse).toList());
        } else {
            String slot = scheduleService.resolveSlot(mode, request.getDrawSlot());
            bundle.draw(drawResultRepository.findByGameModeIdAndDrawDateAndDrawSlot(mode.getId(), request.getDrawDate(), slot)
                    .filter(draw -> draw.getFormatVersion() == mode.getFormatVersion()).map(this::toDrawResponse).orElse(null));
        }
        return ApiResponse.ok("Available draw data loaded", bundle.build(), null, Map.of("history", readiness));
    }
    public ApiResponse<DrawResponse> assignTimeSlot(AssignDrawTimeSlotRequest _request) {
        DrawResult stored = drawResultRepository.findById(_request.drawResultId())
                .orElseThrow(() -> new NotFoundException("Draw not found"));
        GameMode mode = requireMode(stored.getGameMode().getId());
        if (stored.getFormatVersion() != mode.getFormatVersion()) {
            throw new BadRequestException("This draw belongs to a previous format");
        }
        entityManager.refresh(stored);
        if (!"LEGACY_UNASSIGNED".equals(stored.getDrawSlot())) {
            throw new BadRequestException("This draw already has an assigned time slot");
        }
        String slot = scheduleService.resolveSlot(mode, _request.drawSlot());
        if (drawResultRepository.findByGameModeIdAndDrawDateAndDrawSlot(
                mode.getId(), stored.getDrawDate(), slot).isPresent()) {
            throw new BadRequestException("A result already exists for this date and time slot");
        }
        stored.setDrawSlot(slot);
        mode.setTierInputRevision(Math.incrementExact(mode.getTierInputRevision()));
        stored.setDrawTimeLocal(scheduleService.timeFor(mode, slot));
        return ApiResponse.ok("Draw time slot assigned", toDrawResponse(drawResultRepository.save(stored)));
    }

    @Transactional
    public ApiResponse<DrawBundleResponse> getCurrentFormat(GetCurrentFormatDrawsRequest request) {
        var readiness = historyImports.readiness(request.getGameModeId(), null, null, request.getDrawSlot(), 0);
        GameMode mode = requireMode(request.getGameModeId());
        List<DrawResponse> draws = mode.getRules() == null || mode.getRules().getFormatStartDate() == null ? List.of()
                : storedDraws(mode, request.getDrawSlot()).stream()
                .filter(draw -> !draw.getDrawDate().isBefore(mode.getRules().getFormatStartDate()))
                .filter(draw -> !draw.getDrawDate().isAfter(historyCoverage.latestCompleted(mode)))
                .sorted(Comparator.comparing(DrawResult::getDrawDate).thenComparing(DrawResult::getDrawSlot))
                .map(this::toDrawResponse).toList();
        return ApiResponse.ok("Available current format history loaded", DrawBundleResponse.builder()
                .gameMode(toGameModeResponse(mode)).draws(draws).build(), null, Map.of("history", readiness));
    }
    @Transactional
    public DrawResponse getWinningNumbersForCheck(Long gameModeId, String stateCode, LocalDate drawDate) {
        return getWinningNumbersForCheck(gameModeId, stateCode, drawDate, null);
    }

    @Transactional
    public DrawResponse getWinningNumbersForCheck(Long _gameModeId, String _stateCode,
                                                  LocalDate _drawDate, String _drawSlot) {
        GameMode mode = requireMode(_gameModeId);
        String slot = scheduleService.resolveSlot(mode, _drawSlot);
        if (_drawDate != null) {
            DrawResult draw = drawResultRepository.findByGameModeIdAndDrawDateAndDrawSlot(
                    mode.getId(), _drawDate, slot).filter(result -> result.getFormatVersion() == mode.getFormatVersion())
                    .orElseThrow(() -> new BadRequestException("Draw results are not yet stored; request a publication update",
                            "DRAW_RESULT_PENDING", Map.of("gameModeId", mode.getId(), "drawDate", _drawDate, "drawSlot", slot)));
            return toDrawResponse(draw);
        }
        List<DrawResult> draws = storedDraws(mode, slot);
        if (draws.isEmpty()) throw new NotFoundException("No results for the selected time slot");
        return toDrawResponse(draws.get(0));
    }


    public ApiResponse<DrawScheduleResponse> getSchedule(GetDrawScheduleRequest request) {
        GameMode mode = requireMode(request.getGameModeId());
        DrawScheduleService.ScheduledDraw next = scheduleService.next(mode, request.getDrawSlot());

        DrawScheduleResponse resp = DrawScheduleResponse.builder()
                .drawDays(new HashSet<>(mode.getDrawDays()))
                .nextDrawDate(next == null ? null : next.drawDate())
                .drawTimeSlots(scheduleService.slots(mode)).nextDraw(next)
                .drawTimeLocal(next == null ? null : next.drawTimeLocal())
                .drawTimeZoneId(next == null ? null : next.drawTimeZoneId())
                .build();

        return ApiResponse.ok("Schedule loaded", resp);
    }

    @Transactional
    public ApiResponse<DrawSyncStatusResponse> getSyncStatus(GetDrawSyncStatusRequest request) {
        GameMode mode = requireMode(request.getGameModeId());

        LocalDate latestStored = drawResultRepository.findTopByGameModeIdOrderByDrawDateDesc(mode.getId())
                .map(DrawResult::getDrawDate)
                .orElse(null);

        LocalDate latestExpected = computeLatestExpectedDrawDate(mode);

        int missing = estimateMissingDrawCount(mode, latestStored, latestExpected);
        long conflicts = drawConflictRepository.countByGameModeId(mode.getId());
        long unresolved = drawConflictRepository.countByGameModeIdAndDecisionAndAcknowledgedFalse(mode.getId(), ConflictDecision.UNRESOLVED);

        GameModeStatus status = (missing == 0) ? GameModeStatus.UP_TO_DATE : GameModeStatus.OUT_OF_DATE;

        DrawSyncStatusResponse resp = DrawSyncStatusResponse.builder()
                .status(status)
                .latestStoredDrawDate(latestStored)
                .latestExpectedDrawDate(latestExpected)
                .latestStoredDrawSlot(drawResultRepository.findTopByGameModeIdOrderByDrawDateDesc(mode.getId())
                        .map(DrawResult::getDrawSlot).orElse(null))
                .latestExpectedDrawSlot(scheduleService.latestExpected(mode) == null
                        ? null : scheduleService.latestExpected(mode).drawSlot())
                .missingDrawCountEstimate(missing)
                .conflictCount(conflicts)
                .unresolvedConflictCount(unresolved).retainedManualConflictCount(conflicts - unresolved)
                .promptEligibleConflictCount(unresolved)
                .build();

        return ApiResponse.ok("Draw sync status loaded", resp);
    }

    // -----------------------------
    // UPSERT (manual vs real-data)
    // -----------------------------

    @Transactional
    public ApiResponse<DrawBundleResponse> upsert(UpsertDrawRequest request) {
        GameMode mode = requireMode(request.getGameModeId());

        String requestedSlot = scheduleService.resolveSlot(mode, request.getDrawSlot());
        boolean manual = isManualRequest(request);

        if (!manual) {
            if (GameDataLease.busy(mode)) throw new BadRequestException("Background ingestion is running for this game; retry after it finishes",
                    "INGESTION_IN_PROGRESS", Map.of("gameModeId", mode.getId()));
            // Real data mode: ingest date or latest
            IngestedDraw ingested = (request.getDrawDate() == null)
                    ? ingestionService.ingestLatestDrawForSlot(mode.getId(), request.getStateCode(), requestedSlot)
                    : ingestForSlot(mode, request.getStateCode(), request.getDrawDate(), requestedSlot);

            DrawResult saved = saveOfficialFromIngestion(mode, ingested);

            if (saved != null && saved.getOrigin() == DrawOrigin.OFFICIAL) {
                onDrawActiveForNumberBalls(mode, List.of(saved));
            }

            DrawBundleResponse bundle = DrawBundleResponse.builder()
                    .gameMode(toGameModeResponse(mode))
                    .draw(toDrawResponse(saved))
                    .build();

            List<String> missing = new ArrayList<>();
            if (ingested.getJackpotAmount() == null) missing.add("jackpotAmount");
            if (ingested.getCashValue() == null) missing.add("cashValue");
            if (ingested.getDrawTimeLocal() == null) missing.add("drawTimeLocal");
            if (ingested.getDrawTimeZoneId() == null) missing.add("drawTimeZoneId");
            Map<String, Object> metadata = new LinkedHashMap<>();
            metadata.put("ingestion", ingested.getMeta() == null ? Map.of() : ingested.getMeta());
            metadata.put("missingFetchedFields", missing);
            metadata.put("winningNumbersComplete", true);
            metadata.put("drawMetadataComplete", missing.isEmpty());
            List<String> warnings = missing.isEmpty() ? List.of()
                    : List.of("Winning numbers were ingested, but the fetch did not provide: " + String.join(", ", missing));
            return ApiResponse.ok("Official draw ingested", bundle, warnings, metadata);
        }

        // Manual mode requires drawDate + at least one pool
        if (request.getDrawDate() == null) throw new BadRequestException("drawDate is required for manual upsert");
        if ((request.getWhiteNumbers() == null || request.getWhiteNumbers().isEmpty())
                && (request.getRedNumbers() == null || request.getRedNumbers().isEmpty())) {
            throw new BadRequestException("whiteNumbers and/or redNumbers is required for manual upsert");
        }

        if (mode.getRules() != null && mode.getRules().getFormatStartDate() != null
                && request.getDrawDate().isBefore(mode.getRules().getFormatStartDate())) {
            throw new BadRequestException("Draw predates the active game format");
        }
        // Validate numbers vs Rules
        validateNumbers(mode, request.getWhiteNumbers(), request.getRedNumbers());

        Optional<DrawResult> existingOpt = drawResultRepository.findByGameModeIdAndDrawDateAndDrawSlot(mode.getId(), request.getDrawDate(), requestedSlot);
        DrawResult draw = existingOpt.orElseGet(() -> DrawResult.builder()
                .gameMode(mode)
                .drawDate(request.getDrawDate())
                .drawSlot(requestedSlot)
                .drawTimeLocal(scheduleService.timeFor(mode, requestedSlot))
                .formatVersion(mode.getFormatVersion())
                .origin(DrawOrigin.MANUAL)
                .build());

        draw.setActiveValuesChanged(draw.getId() == null || !sameNumbers(mode,
                picksToList(draw, "WHITE"), picksToList(draw, "RED"), request.getWhiteNumbers(), request.getRedNumbers()));
        DrawOrigin priorOrigin = existingOpt.map(DrawResult::getOrigin).orElse(null);
        List<Integer> priorOfficialW = null;
        List<Integer> priorOfficialR = null;

        if (priorOrigin == DrawOrigin.OFFICIAL) {
            // Capture official numbers BEFORE we mutate picks.
            priorOfficialW = picksToList(draw, "WHITE");
            priorOfficialR = picksToList(draw, "RED");
        }

        boolean differsFromPriorOfficial = (priorOrigin == DrawOrigin.OFFICIAL)
                && !sameNumbers(mode, priorOfficialW, priorOfficialR, request.getWhiteNumbers(), request.getRedNumbers());

        if (differsFromPriorOfficial) {
            draw.setOrigin(DrawOrigin.MANUAL);
            replacePicks(draw, request.getWhiteNumbers(), request.getRedNumbers());
        } else if (priorOrigin == DrawOrigin.OFFICIAL) {
            // Manual numbers match official: keep OFFICIAL active and do not overwrite picks.
        } else {
            draw.setOrigin(DrawOrigin.MANUAL);
            replacePicks(draw, request.getWhiteNumbers(), request.getRedNumbers());
        }

        DrawResult saved = drawResultRepository.save(draw);

        onDrawActiveForNumberBalls(mode, List.of(saved));

        createOrUpdateConflictIfOfficialDiffers(
                mode,
                saved,
                priorOrigin,
                priorOfficialW,
                priorOfficialR,
                request.getWhiteNumbers(),
                request.getRedNumbers()
        );

        syncLatestSnapshotFromManualIfLatest(mode, saved, request);

        DrawBundleResponse bundle = DrawBundleResponse.builder()
                .gameMode(toGameModeResponse(mode))
                .draw(toDrawResponse(saved))
                .build();

        return ApiResponse.ok("Manual draw saved", bundle);
    }


    // -----------------------------
    // CONFLICTS
    // -----------------------------

    public PageResponse<DrawConflictResponse> listConflicts(ListDrawConflictsRequest request) {
        if (request == null) throw new BadRequestException("Request body is required");

        int pageNumber = request.getPageNumber() == null ? 0 : request.getPageNumber();
        int pageSize = request.getPageSize() == null ? 25 : request.getPageSize();

        Pageable pageable = PageRequest.of(pageNumber, pageSize, Sort.by(Sort.Order.desc("drawDate")));

        Page<DrawConflict> page = Boolean.TRUE.equals(request.getPendingOnly())
                ? drawConflictRepository.findByGameModeIdAndDecisionAndAcknowledgedFalseOrderByDrawDateDesc(
                        request.getGameModeId(), ConflictDecision.UNRESOLVED, pageable)
                : drawConflictRepository.findByGameModeIdOrderByDrawDateDesc(request.getGameModeId(), pageable);

        List<DrawConflictResponse> items = page.getContent().stream()
                .map(this::toConflictResponse)
                .toList();

        PageResponse.PageMeta meta = PageResponse.PageMeta.builder()
                .pageNumber(page.getNumber())
                .pageSize(page.getSize())
                .totalElements(page.getTotalElements())
                .totalPages(page.getTotalPages())
                .hasNext(page.hasNext())
                .hasPrevious(page.hasPrevious())
                .sort("drawDate,desc")
                .build();

        return PageResponse.<DrawConflictResponse>builder()
                .message("Conflicts loaded")
                .items(items)
                .meta(meta)
                .build();
    }

    @Transactional
    public ApiResponse<Void> acknowledgeConflict(AcknowledgeDrawConflictRequest request) {
        if (request == null || request.getConflictId() == null) {
            throw new BadRequestException("conflictId is required");
        }

        DrawConflict conflict = lockedConflict(request.getConflictId(), request.getExpectedRevision());
        conflict.setAcknowledged(true);
        if (conflict.effectiveDecision() != ConflictDecision.KEEP_MANUAL) conflict.setDecision(ConflictDecision.DISMISSED);
        drawConflictRepository.save(conflict);

        return ApiResponse.ok("Conflict acknowledged", null);
    }

    public ApiResponse<DrawConflictResponse> claimConflictPrompt(AcknowledgeDrawConflictRequest request) {
        DrawConflict conflict = lockedConflict(request.getConflictId(), request.getExpectedRevision());
        boolean show = conflict.promptEligible();
        if (show) { conflict.setAcknowledged(true); conflict.setDecision(ConflictDecision.DISMISSED); }
        return ApiResponse.ok("Conflict prompt state saved", toConflictResponse(conflict), null, Map.of("showPrompt", show));
    }

    private DrawConflict lockedConflict(Long id, Long expectedRevision) {
        Long gameId = drawConflictRepository.findGameModeIdForConflict(id).orElseThrow(() -> new NotFoundException("Conflict not found"));
        requireMode(gameId);
        DrawConflict conflict = drawConflictRepository.findById(id).orElseThrow(() -> new NotFoundException("Conflict not found"));
        if (expectedRevision != null && expectedRevision != conflict.getRevision())
            throw new BadRequestException("Conflict changed; reload both versions before choosing", "CONFLICT_CHANGED",
                    Map.of("conflictId", id, "currentRevision", conflict.getRevision()));
        return conflict;
    }

    @Transactional
    public ApiResponse<Void> resolveConflict(ResolveDrawConflictRequest request) {
        if (request == null || request.getConflictId() == null || request.getResolution() == null) {
            throw new BadRequestException("conflictId and resolution are required");
        }

        DrawConflict conflict = lockedConflict(request.getConflictId(), request.getExpectedRevision());

        DrawResult draw = conflict.getDrawResult();

        List<Integer> manualW = readIntList(conflict.getManualWhiteJson());
        List<Integer> manualR = readIntList(conflict.getManualRedJson());
        List<Integer> officialW = readIntList(conflict.getOfficialWhiteJson());
        List<Integer> officialR = readIntList(conflict.getOfficialRedJson());

        if (request.getResolution() == ResolveDrawConflictRequest.Resolution.OFFICIAL) {
            validateNumbers(draw.getGameMode(), officialW, officialR);
            draw.setActiveValuesChanged(!sameNumbers(draw.getGameMode(), picksToList(draw, "WHITE"), picksToList(draw, "RED"), officialW, officialR));
            draw.setOrigin(DrawOrigin.OFFICIAL);
            replacePicks(draw, officialW, officialR);

            DrawResult saved = drawResultRepository.save(draw);

            onDrawActiveForNumberBalls(saved.getGameMode(), List.of(saved));

            updateGameModeWinningSnapshotIfLatest(saved.getGameMode(), saved, officialW, officialR);
            drawConflictRepository.delete(conflict);
        } else {
            draw.setOrigin(DrawOrigin.MANUAL);
            conflict.setDecision(ConflictDecision.KEEP_MANUAL); conflict.setAcknowledged(true);

            DrawResult saved = drawResultRepository.save(draw);

            onDrawActiveForNumberBalls(saved.getGameMode(), List.of(saved));

            updateGameModeWinningSnapshotIfLatest(saved.getGameMode(), saved, manualW, manualR);
        }

        return ApiResponse.ok("Conflict resolved", null);
    }


    // -----------------------------
    // ensure up-to-date
    // -----------------------------

    // -----------------------------
    // save / map helpers
    // -----------------------------

    public int storeImportedHistory(HistoryImportService.Plan plan, List<IngestedDraw> page) {
        GameMode mode = requireMode(plan.gameModeId());
        var job = historyImports.lease(mode, plan);
        int blocked = 0;
        for (IngestedDraw draw : page) {
            if (draw.getDrawDate() == null || draw.getDrawDate().isBefore(job.getRangeStart()) || draw.getDrawDate().isAfter(job.getRangeEnd())) continue;
            String slot = resolveIngestedSlot(mode, draw);
            var existing = drawResultRepository.findByGameModeIdAndDrawDateAndDrawSlot(mode.getId(), draw.getDrawDate(), slot);
            job.setProcessedDraws(job.getProcessedDraws() + 1);
            if (existing.isPresent()) {
                if (existing.get().getFormatVersion() != plan.formatVersion()) blocked++;
                continue;
            }
            saveOfficialFromIngestion(mode, draw);
            job.setInsertedDraws(job.getInsertedDraws() + 1); job.setDerivedStateDirty(true);
        }
        drawResultRepository.flush();
        var state = historyCoverage.coverage(mode, job.getRangeStart(), job.getRangeEnd(), null);
        job.setAvailableDraws(state.available()); job.setExpectedDraws(state.expected()); job.setMissingDraws(state.missing().size());
        job.setLeaseUntil(Instant.now().plusSeconds(120)); job.setUpdatedAt(Instant.now());
        return blocked;
    }

    public void storeSynchronizedDraw(SynchronizationService.Plan plan, IngestedDraw incoming) {
        GameMode mode = requireMode(plan.gameModeId());
        var job = synchronization.lease(mode, plan);
        if (incoming.getDrawDate() == null || incoming.getDrawDate().isBefore(plan.start())
                || incoming.getDrawDate().isAfter(plan.end())) return;
        String slot = resolveIngestedSlot(mode, incoming);
        if (plan.slot() != null && !plan.slot().equals(slot)) return;
        var existing = drawResultRepository.findByGameModeIdAndDrawDateAndDrawSlot(mode.getId(), incoming.getDrawDate(), slot);
        if (existing.isPresent() && existing.get().getFormatVersion() != plan.formatVersion()) {
            job.setFailed(job.getFailed() + 1); return;
        }
        if (plan.kind() == com.lotteryapp.lottery.domain.history.SynchronizationJob.Kind.PUBLICATION && existing.isPresent()) return;
        boolean added = existing.isEmpty();
        DrawResult saved = saveOfficialFromIngestion(mode, incoming);
        var conflict = drawConflictRepository.findByDrawResultId(saved.getId());
        if (saved.getOrigin() == DrawOrigin.MANUAL && conflict.isPresent()) {
            if (conflict.get().effectiveDecision() == ConflictDecision.UNRESOLVED) job.setConflicted(job.getConflicted() + 1);
            else job.setUnchanged(job.getUnchanged() + 1);
        }
        else if (added) job.setAdded(job.getAdded() + 1);
        else if (saved.isActiveValuesChanged()) job.setCorrected(job.getCorrected() + 1);
        else job.setUnchanged(job.getUnchanged() + 1);
        if (saved.isActiveValuesChanged()) job.setDerivedStateDirty(true);
        job.setLeaseUntil(Instant.now().plusSeconds(120)); GameDataLease.renew(mode, plan.token());
    }

    public void rebuildSynchronizedHistory(SynchronizationService.Plan plan) {
        GameMode mode = requireMode(plan.gameModeId());
        var job = synchronization.lease(mode, plan);
        if (!job.isDerivedStateDirty()) return;
        var history = drawResultRepository.findByGameModeIdAndDrawDateBetweenOrderByDrawDateAsc(mode.getId(),
                mode.getRules().getFormatStartDate(), LocalDate.now(RuleChangeService.zoneFor(mode))).stream()
                .filter(draw -> draw.getFormatVersion() == mode.getFormatVersion()).toList();
        var balls = numberBallService.getBallsByGameModeId(mode.getId());
        if (balls.isEmpty()) { numberBallService.initializeForGameMode(mode); balls = numberBallService.getBallsByGameModeId(mode.getId()); }
        numberBallLifecycleService.recomputeFromStoredHistory(mode, history, balls); numberBallService.saveAll(balls);
        job.setDerivedStateDirty(false);
    }

    public void rebuildImportedHistory(HistoryImportService.Plan plan) {
        GameMode mode = requireMode(plan.gameModeId());
        var job = historyImports.lease(mode, plan);
        if (!job.isDerivedStateDirty()) return;
        List<DrawResult> history = drawResultRepository.findByGameModeIdAndDrawDateBetweenOrderByDrawDateAsc(
                mode.getId(), job.getRangeStart(), LocalDate.now(RuleChangeService.zoneFor(mode))).stream()
                .filter(draw -> draw.getFormatVersion() == mode.getFormatVersion()).toList();
        List<NumberBall> balls = numberBallService.getBallsByGameModeId(mode.getId());
        if (balls.isEmpty()) {
            numberBallService.initializeForGameMode(mode); balls = numberBallService.getBallsByGameModeId(mode.getId());
        }
        numberBallLifecycleService.recomputeFromStoredHistory(mode, history, balls);
        numberBallService.saveAll(balls);
        job.setDerivedStateDirty(false);
    }

    private DrawResult saveOfficialFromIngestion(GameMode mode, IngestedDraw ingested) {
        if (ingested == null || ingested.getDrawDate() == null) {
            throw new BadRequestException("Ingested draw missing drawDate");
        }

        // ✅ Normalize/split numbers using Rules BEFORE we compare/save.
        if (mode.getRules() != null && mode.getRules().getFormatStartDate() != null
                && ingested.getDrawDate().isBefore(mode.getRules().getFormatStartDate())) {
            throw new BadRequestException("Draw predates the active game format");
        }
        String slot = resolveIngestedSlot(mode, ingested);
        SplitNumbers official = splitIngestedNumbersByRules(mode, ingested);
        List<Integer> officialW = official.white();
        List<Integer> officialR = official.red();

        DrawResult draw = drawResultRepository.findByGameModeIdAndDrawDateAndDrawSlot(mode.getId(), ingested.getDrawDate(), slot)
                .orElseGet(() -> DrawResult.builder()
                        .gameMode(mode)
                        .drawDate(ingested.getDrawDate())
                        .drawSlot(slot)
                        .drawTimeLocal(scheduleService.timeFor(mode, slot))
                        .formatVersion(mode.getFormatVersion())
                        .build());

        draw.setOfficialSourceId(ingested.getSourceId());
        draw.setOfficialFetchedAt(ingested.getFetchedAt());
        Map<String, Object> sourceDetails = new LinkedHashMap<>(ingested.getMeta() == null ? Map.of() : ingested.getMeta());
        sourceDetails.remove("ingestion");
        sourceDetails.remove("scheduleLookup");
        try {
            draw.setOfficialSourceDetailsJson(objectMapper.writeValueAsString(sourceDetails));
        } catch (com.fasterxml.jackson.core.JsonProcessingException exception) {
            throw new IllegalStateException("Cannot retain draw source provenance", exception);
        }

        // if there is an active manual draw and official differs, store official snapshot as conflict instead of overwriting
        if (draw.getId() != null && draw.getOrigin() == DrawOrigin.MANUAL) {
            List<Integer> manualW = picksToList(draw, "WHITE");
            List<Integer> manualR = picksToList(draw, "RED");

            var retained = drawConflictRepository.findByDrawResultId(draw.getId());
            boolean keepManual = retained.isPresent() && retained.get().effectiveDecision() != ConflictDecision.UNRESOLVED;
            if (keepManual || !sameNumbers(mode, manualW, manualR, officialW, officialR)) {
                createOrUpdateConflict(mode, draw, manualW, manualR, officialW, officialR);
                return draw; // keep manual active
            }
            retained.ifPresent(drawConflictRepository::delete);
        }

        boolean changed = draw.getId() == null || !sameNumbers(mode,
                picksToList(draw, "WHITE"), picksToList(draw, "RED"), officialW, officialR);
        if (ingested.getDrawTimeLocal() != null) draw.setDrawTimeLocal(ingested.getDrawTimeLocal());
        if (ingested.getDrawTimeZoneId() != null) draw.setDrawTimeZoneId(ingested.getDrawTimeZoneId());
        if (ingested.getJackpotAmount() != null) draw.setJackpotAmount(ingested.getJackpotAmount());
        if (ingested.getCashValue() != null) draw.setCashValue(ingested.getCashValue());
        if (ingested.getMultiplier() != null) draw.setMultiplier(ingested.getMultiplier());
        draw.setOrigin(DrawOrigin.OFFICIAL);
        if (changed) {
            draw.setActiveValuesChanged(true);
            replacePicks(draw, officialW, officialR);
        }

        DrawResult saved = drawResultRepository.save(draw);

        // update GameMode snapshot if newest (your method already snapshots from DrawResult picks)
        syncLatestSnapshotFromIngestionIfLatest(mode, saved);

        return saved;
    }

    private void syncLatestSnapshotFromIngestionIfLatest(GameMode mode, DrawResult draw) {
        if (!isLatest(mode, draw)) return;

        mode.setLatestDrawDate(draw.getDrawDate());
            mode.setLatestDrawSlot(draw.getDrawSlot());

        List<Integer> white = picksToList(draw, "WHITE");
        List<Integer> red = picksToList(draw, "RED");

        mode.setLatestWhiteWinningCsv(csv(white));
        mode.setLatestRedWinningCsv(csv(red));

        gameModeRepository.save(mode);
    }

    private void syncLatestSnapshotFromManualIfLatest(GameMode mode, DrawResult draw, UpsertDrawRequest req) {
        if (isLatest(mode, draw)) {
            mode.setLatestDrawDate(draw.getDrawDate());
            mode.setLatestDrawSlot(draw.getDrawSlot());
            mode.setLatestWhiteWinningCsv(csv(req.getWhiteNumbers()));
            mode.setLatestRedWinningCsv(csv(req.getRedNumbers()));

            if (req.getJackpotAmount() != null) mode.setLatestJackpotAmount(req.getJackpotAmount());
            if (req.getCashValue() != null) mode.setLatestCashValue(req.getCashValue());
            if (req.getDrawTimeLocal() != null) mode.setDrawTimeLocal(req.getDrawTimeLocal());
            if (req.getDrawTimeZoneId() != null) mode.setDrawTimeZoneId(req.getDrawTimeZoneId());

            gameModeRepository.save(mode);
        }
    }

    private void updateGameModeWinningSnapshotIfLatest(GameMode mode, DrawResult draw, List<Integer> white, List<Integer> red) {
        if (isLatest(mode, draw)) {
            mode.setLatestDrawDate(draw.getDrawDate());
            mode.setLatestDrawSlot(draw.getDrawSlot());
            mode.setLatestWhiteWinningCsv(csv(white));
            mode.setLatestRedWinningCsv(csv(red));
            gameModeRepository.save(mode);
        }
    }

    private void createOrUpdateConflictIfOfficialDiffers(
            GameMode mode,
            DrawResult savedDraw,
            DrawOrigin priorOrigin,
            List<Integer> priorOfficialW,
            List<Integer> priorOfficialR,
            List<Integer> manualW,
            List<Integer> manualR
    ) {
        if (savedDraw.getId() == null) return;

        Optional<DrawConflict> existingConflictOpt = drawConflictRepository.findByDrawResultId(savedDraw.getId());

        // Case A: Manual entry happened AFTER we already had OFFICIAL data for this date.
        // If numbers differ, create/update conflict (stores BOTH sets) and keep MANUAL active.
        if (priorOrigin == DrawOrigin.OFFICIAL && priorOfficialW != null && priorOfficialR != null) {
            if (!sameNumbers(mode, manualW, manualR, priorOfficialW, priorOfficialR)) {
                createOrUpdateConflict(mode, savedDraw, manualW, manualR, priorOfficialW, priorOfficialR);
            } else {
                // If a conflict somehow exists but numbers now match, remove the conflict.
                existingConflictOpt.ifPresent(drawConflictRepository::delete);
            }
            return;
        }

        // Case B: Manual draw already existed, OFFICIAL arrived later and created a conflict.
        // If user edits the manual numbers, keep the conflict row and update the manual snapshot.
        if (savedDraw.getOrigin() == DrawOrigin.MANUAL && existingConflictOpt.isPresent()) {
            DrawConflict c = existingConflictOpt.get();
            if (sameNumbers(mode, manualW, manualR, readIntList(c.getOfficialWhiteJson()), readIntList(c.getOfficialRedJson()))) {
                savedDraw.setOrigin(DrawOrigin.OFFICIAL); drawConflictRepository.delete(c); return;
            }
            boolean edited = !sameNumbers(mode, manualW, manualR, readIntList(c.getManualWhiteJson()), readIntList(c.getManualRedJson()));
            if (edited) { c.setRevision(c.getRevision() + 1); c.setDecision(ConflictDecision.UNRESOLVED); c.setAcknowledged(false); }
            c.setManualWhiteJson(writeJson(manualW));
            c.setManualRedJson(writeJson(manualR));
            drawConflictRepository.save(c);
        }
    }

    private void createOrUpdateConflict(GameMode mode, DrawResult draw, List<Integer> manualW, List<Integer> manualR, List<Integer> officialW, List<Integer> officialR) {
        DrawConflict conflict = drawConflictRepository.findByDrawResultId(draw.getId())
                .orElseGet(() -> DrawConflict.builder()
                        .drawResult(draw)
                        .gameModeId(mode.getId())
                        .drawDate(draw.getDrawDate())
                        .build());

        if (conflict.getId() != null && (!sameNumbers(mode, manualW, manualR,
                readIntList(conflict.getManualWhiteJson()), readIntList(conflict.getManualRedJson()))
                || !sameNumbers(mode, officialW, officialR, readIntList(conflict.getOfficialWhiteJson()), readIntList(conflict.getOfficialRedJson()))))
            conflict.setRevision(conflict.getRevision() + 1);
        if (conflict.isAcknowledged() && conflict.getDecision() == ConflictDecision.UNRESOLVED)
            conflict.setDecision(ConflictDecision.DISMISSED);

        conflict.setManualWhiteJson(writeJson(manualW));
        conflict.setManualRedJson(writeJson(manualR));
        conflict.setOfficialWhiteJson(writeJson(officialW));
        conflict.setOfficialRedJson(writeJson(officialR));

        drawConflictRepository.save(conflict);
    }

    private void replacePicks(DrawResult draw, List<Integer> white, List<Integer> red) {
        var mode = draw.getGameMode();
        if (!sameNumbers(mode, draw.getPicks().stream()
                        .filter(p -> p.getPoolType() == com.lotteryapp.lottery.domain.numbers.PoolType.WHITE)
                        .sorted(Comparator.comparingInt(DrawPick::getPosition)).map(DrawPick::getNumberValue).toList(),
                draw.getPicks().stream()
                        .filter(p -> p.getPoolType() == com.lotteryapp.lottery.domain.numbers.PoolType.RED)
                        .sorted(Comparator.comparingInt(DrawPick::getPosition)).map(DrawPick::getNumberValue).toList(),
                normalize(white), normalize(red))) {
            mode.setTierInputRevision(Math.incrementExact(mode.getTierInputRevision()));
        }
        Map<String, DrawPick> existing = draw.getPicks().stream().collect(Collectors.toMap(
                pick -> pick.getPoolType() + ":" + pick.getPosition(), pick -> pick));
        Set<String> retained = new HashSet<>();
        for (var pool : com.lotteryapp.lottery.domain.numbers.PoolType.values()) {
            List<Integer> values = normalize(pool == com.lotteryapp.lottery.domain.numbers.PoolType.WHITE ? white : red);
            for (int index = 0; index < values.size(); index++) {
                int position = index + 1;
                String key = pool + ":" + position;
                retained.add(key);
                DrawPick pick = existing.get(key);
                if (pick == null) {
                    pick = DrawPick.builder().drawResult(draw).poolType(pool).position(position).build();
                    draw.getPicks().add(pick);
                }
                pick.setNumberValue(values.get(index));
            }
        }
        draw.getPicks().removeIf(pick -> !retained.contains(pick.getPoolType() + ":" + pick.getPosition()));
    }

    private DrawResponse toDrawResponse(DrawResult draw) {
        DrawConflict conflict = (draw.getId() == null) ? null : drawConflictRepository.findByDrawResultId(draw.getId()).orElse(null);

        List<Integer> white = draw.getPicks().stream()
                .filter(p -> p.getPoolType() == com.lotteryapp.lottery.domain.numbers.PoolType.WHITE)
                .sorted(Comparator.comparingInt(DrawPick::getPosition))
                .map(DrawPick::getNumberValue)
                .toList();

        List<Integer> red = draw.getPicks().stream()
                .filter(p -> p.getPoolType() == com.lotteryapp.lottery.domain.numbers.PoolType.RED)
                .sorted(Comparator.comparingInt(DrawPick::getPosition))
                .map(DrawPick::getNumberValue)
                .toList();

        return DrawResponse.builder()
                .id(draw.getId())
                .officialSourceId(draw.getOfficialSourceId()).officialFetchedAt(draw.getOfficialFetchedAt())
                .drawDate(draw.getDrawDate())
                .origin(draw.getOrigin())
                .drawSlot(draw.getDrawSlot()).drawTimeLocal(draw.getDrawTimeLocal())
                .drawTimeZoneId(draw.getDrawTimeZoneId())
                .drawAt(draw.getDrawTimeLocal() == null || draw.getDrawTimeZoneId() == null ? null
                        : draw.getDrawDate().atTime(draw.getDrawTimeLocal())
                                .atZone(java.time.ZoneId.of(draw.getDrawTimeZoneId())).toInstant())
                .jackpotAmount(draw.getJackpotAmount()).cashValue(draw.getCashValue()).multiplier(draw.getMultiplier())
                .formatVersion(draw.getFormatVersion())
                .whiteNumbers(white)
                .redNumbers(red)
                .hasConflict(conflict != null)
                .conflictId(conflict == null ? null : conflict.getId())
                .conflictAcknowledged(conflict != null && conflict.isAcknowledged())
                .conflictDecision(conflict == null ? null : conflict.effectiveDecision())
                .conflictRevision(conflict == null ? null : conflict.getRevision())
                .conflictResolved(conflict != null && conflict.effectiveDecision() != ConflictDecision.UNRESOLVED)
                .conflictPromptEligible(conflict != null && conflict.promptEligible()).canUseOfficial(conflict != null)
                .build();
    }

    private DrawConflictResponse toConflictResponse(DrawConflict c) {
        return DrawConflictResponse.builder()
                .id(c.getId())
                .drawResultId(c.getDrawResult().getId())
                .gameModeId(c.getGameModeId())
                .drawDate(c.getDrawDate()).drawSlot(c.getDrawResult().getDrawSlot())
                .manualWhite(readIntList(c.getManualWhiteJson()))
                .manualRed(readIntList(c.getManualRedJson()))
                .officialWhite(readIntList(c.getOfficialWhiteJson()))
                .officialRed(readIntList(c.getOfficialRedJson()))
                .acknowledged(c.isAcknowledged())
                .decision(c.effectiveDecision()).revision(c.getRevision())
                .resolved(c.effectiveDecision() != ConflictDecision.UNRESOLVED).promptEligible(c.promptEligible()).canUseOfficial(true)
                .build();
    }

    // -----------------------------
    // schedule helpers
    // -----------------------------

    private void onDrawActiveForNumberBalls(GameMode mode, List<DrawResult> draws) {
        if (draws == null || draws.stream().noneMatch(DrawResult::isActiveValuesChanged)) return;
        LocalDate today = LocalDate.now(RuleChangeService.zoneFor(mode));
        List<DrawResult> history = drawResultRepository.findByGameModeIdOrderByDrawDateDesc(mode.getId(), Pageable.unpaged())
                .stream().filter(draw -> !draw.getDrawDate().isAfter(today)
                        && (mode.getRules().getFormatStartDate() == null || !draw.getDrawDate().isBefore(mode.getRules().getFormatStartDate()))).toList();
        List<NumberBall> balls = numberBallService.getBallsByGameModeId(mode.getId());
        numberBallLifecycleService.recomputeFromStoredHistory(mode, history, balls);
        numberBallService.saveAll(balls);
        draws.forEach(draw -> draw.setActiveValuesChanged(false));
    }

    private LocalDate computeLatestExpectedDrawDate(GameMode mode) {
        DrawScheduleService.ScheduledDraw draw = scheduleService.latestExpected(mode);
        return draw == null ? LocalDate.now(RuleChangeService.zoneFor(mode)).minusDays(1) : draw.drawDate();
    }

    private LocalDate computeNextDrawDate(GameMode mode) {
        DrawScheduleService.ScheduledDraw draw = scheduleService.next(mode);
        return draw == null ? null : draw.drawDate();
    }

    private int estimateMissingDrawCount(GameMode mode, LocalDate latestStored, LocalDate latestExpected) {
        if (latestExpected == null) return 0;
        LocalDate start = latestStored == null ? latestExpected : latestStored;
        return (int) scheduleService.between(mode, start, latestExpected).stream()
                .filter(scheduleService::hasOccurred)
                .filter(draw -> drawResultRepository.findByGameModeIdAndDrawDateAndDrawSlot(
                        mode.getId(), draw.drawDate(), draw.drawSlot()).isEmpty())
                .count();
    }

    private List<LocalDate> computeMissingDrawDates(GameMode mode, LocalDate latestStored, LocalDate latestExpected) {
        if (latestExpected == null) return List.of();
        if (latestStored == null) return List.of(latestExpected);

        if (!latestStored.isBefore(latestExpected)) return List.of();

        Set<DrawDay> drawDays = mode.getDrawDays();
        LocalDate d = latestStored.plusDays(1);

        List<LocalDate> out = new ArrayList<>();
        while (!d.isAfter(latestExpected)) {
            if (drawDays.contains(mapDay(d.getDayOfWeek()))) out.add(d);
            d = d.plusDays(1);
        }
        return out;
    }

    private static DrawDay mapDay(DayOfWeek dow) {
        return switch (dow) {
            case MONDAY -> DrawDay.MONDAY;
            case TUESDAY -> DrawDay.TUESDAY;
            case WEDNESDAY -> DrawDay.WEDNESDAY;
            case THURSDAY -> DrawDay.THURSDAY;
            case FRIDAY -> DrawDay.FRIDAY;
            case SATURDAY -> DrawDay.SATURDAY;
            case SUNDAY -> DrawDay.SUNDAY;
        };
    }

    private static ZoneId safeZone(String zoneId) {
        if (zoneId == null || zoneId.isBlank()) return null;
        try {
            return ZoneId.of(zoneId);
        } catch (Exception e) {
            return null;
        }
    }

    // -----------------------------
    // validation + utils
    // -----------------------------

    private boolean isManualRequest(UpsertDrawRequest r) {
        return (r.getWhiteNumbers() != null && !r.getWhiteNumbers().isEmpty())
                || (r.getRedNumbers() != null && !r.getRedNumbers().isEmpty())
                || r.getJackpotAmount() != null
                || r.getCashValue() != null
                || r.getDrawTimeLocal() != null
                || (r.getDrawTimeZoneId() != null && !r.getDrawTimeZoneId().isBlank());
    }

    private void validateNumbers(GameMode mode, List<Integer> white, List<Integer> red) {
        if (mode.getRules() == null) throw new BadRequestException("Rules are required to validate manual draws");

        var rules = mode.getRules();

        if (white != null && !white.isEmpty()) {
            if (rules.getWhitePickCount() != null && white.size() != rules.getWhitePickCount()) {
                throw new BadRequestException("whiteNumbers must have exactly " + rules.getWhitePickCount() + " values");
            }
            for (Integer n : white) {
                if (n == null) continue;
                if (n < rules.getWhiteMin() || n > rules.getWhiteMax()) {
                    throw new BadRequestException("whiteNumbers contains out-of-range value: " + n);
                }
            }
        }

        if (red != null && !red.isEmpty()) {
            if (rules.getRedPickCount() != null && red.size() != rules.getRedPickCount()) {
                throw new BadRequestException("redNumbers must have exactly " + rules.getRedPickCount() + " values");
            }
            if (rules.getRedMin() != null && rules.getRedMax() != null) {
                for (Integer n : red) {
                    if (n == null) continue;
                    if (n < rules.getRedMin() || n > rules.getRedMax()) {
                        throw new BadRequestException("redNumbers contains out-of-range value: " + n);
                    }
                }
            }
        }
    }

    private GameMode requireMode(Long id) {
        if (id == null) throw new BadRequestException("gameModeId is required");
        return changeService.activateDueForGame(id);
    }

    private boolean isLatest(GameMode mode, DrawResult draw) {
        return drawResultRepository.findTopByGameModeIdOrderByDrawDateDesc(mode.getId())
                .map(latest -> latest.getId().equals(draw.getId())).orElse(true);
    }

    private static String csv(List<Integer> nums) {
        if (nums == null || nums.isEmpty()) return null;
        return nums.stream().filter(Objects::nonNull).map(String::valueOf).collect(Collectors.joining(","));
    }

    private String writeJson(List<Integer> nums) {
        try {
            if (nums == null) return null;
            return objectMapper.writeValueAsString(nums);
        } catch (Exception e) {
            throw new BadRequestException("Failed to write JSON");
        }
    }

    private List<Integer> readIntList(String json) {
        try {
            if (json == null || json.isBlank()) return List.of();
            return objectMapper.readValue(json, new TypeReference<List<Integer>>() {});
        } catch (Exception e) {
            return List.of();
        }
    }

    private static boolean sameNumbers(GameMode mode, List<Integer> mw, List<Integer> mr, List<Integer> ow, List<Integer> orr) {
        return comparePool(mw, ow, mode.getRules().getWhiteOrdered()) && comparePool(mr, orr, mode.getRules().getRedOrdered());
    }

    private static boolean comparePool(List<Integer> left, List<Integer> right, Boolean ordered) {
        List<Integer> a = new ArrayList<>(normalize(left)), b = new ArrayList<>(normalize(right));
        if (!Boolean.TRUE.equals(ordered)) { Collections.sort(a); Collections.sort(b); }
        return a.equals(b);
    }

    private static List<Integer> normalize(List<Integer> in) {
        if (in == null) return List.of();
        return in.stream().filter(Objects::nonNull).toList();
    }

    private static List<Integer> picksToList(DrawResult draw, String pool) {
        var pt = "WHITE".equals(pool)
                ? com.lotteryapp.lottery.domain.numbers.PoolType.WHITE
                : com.lotteryapp.lottery.domain.numbers.PoolType.RED;

        return draw.getPicks().stream()
                .filter(p -> p.getPoolType() == pt)
                .sorted(Comparator.comparingInt(DrawPick::getPosition))
                .map(DrawPick::getNumberValue)
                .toList();
    }

    private GameModeResponse toGameModeResponse(GameMode m) {
        return GameModeResponse.builder()
                .id(m.getId())
                .historyImport(historyImports.peek(m.getId()))
                .drawScheduleHistory(m.getDrawScheduleHistory().stream().map(period ->
                        new com.lotteryapp.lottery.dto.gamemode.DrawSchedulePeriodDto(period.getSlotKey(), period.getStartDate(),
                                period.getEndDate(), period.days(), period.getSourceRef())).toList())
                .ownership(m.getOwnership()).lifecycle(m.getLifecycle()).setupStatus(m.getSetupStatus())
                .lastInformationCheckAt(m.getLastInformationCheckAt()).informationCheckError(m.getInformationCheckError())
                .informationCheckDetails(GameInformationCheckState.details(m))
                .pendingOfficialInfoJson(m.getPendingOfficialInfoJson())
                .manualFields(new HashSet<>(m.getManualFields())).fieldConflicts(GameInformationProposals.responses(m))
                .modeKey(m.getModeKey())
                .displayName(m.getDisplayName())
                .scope(m.getScope())
                .jurisdictionCode(m.getJurisdiction() == null ? null : m.getJurisdiction().getCode())
                .rulesId(m.getRules() == null ? null : m.getRules().getId())
                .tierRangeStartDate(m.getTierRangeStartDate())
                .tierRangeEndDate(m.getTierRangeEndDate())
                .drawDays(new HashSet<>(m.getDrawDays()))
                .nextDrawDate(computeNextDrawDate(m))
                .drawTimeSlots(scheduleService.slots(m)).nextDraw(scheduleService.next(m))
                .formatVersion(m.getFormatVersion()).availableStateCodes(new HashSet<>(m.getAvailableStateCodes()))
                .drawTimeLocal(m.getDrawTimeLocal())
                .drawTimeZoneId(m.getDrawTimeZoneId())
                .latestDrawDate(m.getLatestDrawDate()).latestDrawSlot(m.getLatestDrawSlot())
                .stateAvailabilityKnown(m.getScope() == GameScope.STATE_ONLY || !m.getAvailableStateCodes().isEmpty())
                .latestWhiteWinningCsv(m.getLatestWhiteWinningCsv())
                .latestRedWinningCsv(m.getLatestRedWinningCsv())
                .latestJackpotAmount(m.getLatestJackpotAmount())
                .latestCashValue(m.getLatestCashValue())
                .status(m.getStatus())
                .build();
    }

    public static class RebuildDrawSyncResult {
        private final boolean success;
        private final Long gameModeId;
        private final String modeKey;
        private final String stateCode;
        private final LocalDate start;
        private final LocalDate end;

        private final int ingestedInRange;
        private final int saved;
        private final int drawsInDb;

        private final String errorType;
        private final String errorMessage;

        private RebuildDrawSyncResult(
                boolean success,
                Long gameModeId,
                String modeKey,
                String stateCode,
                LocalDate start,
                LocalDate end,
                int ingestedInRange,
                int saved,
                int drawsInDb,
                String errorType,
                String errorMessage
        ) {
            this.success = success;
            this.gameModeId = gameModeId;
            this.modeKey = modeKey;
            this.stateCode = stateCode;
            this.start = start;
            this.end = end;
            this.ingestedInRange = ingestedInRange;
            this.saved = saved;
            this.drawsInDb = drawsInDb;
            this.errorType = errorType;
            this.errorMessage = errorMessage;
        }

        public static RebuildDrawSyncResult success(
                Long gameModeId,
                String modeKey,
                String stateCode,
                LocalDate start,
                LocalDate end,
                int ingestedInRange,
                int saved,
                int drawsInDb
        ) {
            return new RebuildDrawSyncResult(true, gameModeId, modeKey, stateCode, start, end,
                    ingestedInRange, saved, drawsInDb, null, null);
        }

        public static RebuildDrawSyncResult failed(
                Long gameModeId,
                String modeKey,
                String stateCode,
                LocalDate start,
                LocalDate end,
                Exception ex
        ) {
            return new RebuildDrawSyncResult(false, gameModeId, modeKey, stateCode, start, end,
                    0, 0, 0, ex.getClass().getSimpleName(), ex.getMessage());
        }

        public boolean isSuccess() { return success; }
        public Long getGameModeId() { return gameModeId; }
        public String getModeKey() { return modeKey; }
        public String getStateCode() { return stateCode; }
        public LocalDate getStart() { return start; }
        public LocalDate getEnd() { return end; }
        public int getIngestedInRange() { return ingestedInRange; }
        public int getSaved() { return saved; }
        public int getDrawsInDb() { return drawsInDb; }
        public String getErrorType() { return errorType; }
        public String getErrorMessage() { return errorMessage; }
    }

    private List<DrawResult> storedDraws(GameMode _mode, String _slot) {
        String slot = _slot == null || _slot.isBlank() ? null : scheduleService.resolveSlot(_mode, _slot);
        return drawResultRepository.findByGameModeIdOrderByDrawDateDesc(_mode.getId(), Pageable.unpaged())
                .stream().filter(draw -> draw.getFormatVersion() == _mode.getFormatVersion())
                .filter(draw -> slot == null || slot.equals(draw.getDrawSlot())).toList();
    }

    private IngestedDraw ingestForSlot(GameMode _mode, String _state, LocalDate _date, String _slot) {
        return ingestionService.ingestDrawByDateForSlot(_mode.getId(), _state, _date, _slot);
    }

    private String resolveIngestedSlot(GameMode _mode, IngestedDraw _draw) {
        if (_draw.getDrawSlot() != null && !_draw.getDrawSlot().isBlank()) {
            return scheduleService.resolveSlot(_mode, _draw.getDrawSlot());
        }
        if (scheduleService.slots(_mode).size() == 1) return scheduleService.resolveSlot(_mode, null);
        List<String> matches = scheduleService.slots(_mode).stream()
                .filter(slot -> slot.drawTimeLocal().equals(_draw.getDrawTimeLocal()))
                .map(DrawTimeSlotDto::slotKey).toList();
        if (matches.size() != 1) throw new BadRequestException("Official result has no unambiguous time slot");
        return matches.get(0);
    }

    private record SplitNumbers(List<Integer> white, List<Integer> red) {}

    private SplitNumbers splitIngestedNumbersByRules(GameMode mode, IngestedDraw ingested) {
        List<Integer> w = normalizeInts(ingested == null ? null : ingested.getWhiteNumbers());
        List<Integer> r = normalizeInts(ingested == null ? null : ingested.getRedNumbers());

        // If we don't have rules yet, don't guess.
        if (mode.getRules() == null) {
            return new SplitNumbers(w, r);
        }

        Integer whitePickCountObj = mode.getRules().getWhitePickCount();
        Integer redPickCountObj = mode.getRules().getRedPickCount();

        int whitePickCount = (whitePickCountObj == null) ? -1 : whitePickCountObj;
        int redPickCount = (redPickCountObj == null) ? 0 : redPickCountObj;

        // If ingestion already provided reds, just validate and use.
        if (!r.isEmpty()) {
            validateNumbers(mode, w, r);
            return new SplitNumbers(w, r);
        }

        // No-red games: merge any accidental reds (none here) and validate count if known.
        if (redPickCount <= 0) {
            if (whitePickCount > 0 && w.size() != whitePickCount) {
                throw new BadRequestException("Winning number count mismatch: expected "
                        + whitePickCount + " white numbers, got " + w.size());
            }
            validateNumbers(mode, w, List.of());
            return new SplitNumbers(w, List.of());
        }

        // Red-ball games:
        if (whitePickCount <= 0) {
            throw new BadRequestException("Rules missing whitePickCount; cannot split red numbers for modeKey=" + mode.getModeKey());
        }

        int expectedTotal = whitePickCount + redPickCount;

        // If parser put everything into whiteNumbers, split tail into red.
        if (w.size() == expectedTotal) {
            List<Integer> whites = new ArrayList<>(w.subList(0, whitePickCount));
            List<Integer> reds = new ArrayList<>(w.subList(whitePickCount, expectedTotal));
            validateNumbers(mode, whites, reds);
            return new SplitNumbers(whites, reds);
        }

        throw new BadRequestException("Winning number count mismatch: expected total "
                + expectedTotal + " (" + whitePickCount + " white + " + redPickCount + " red), got " + w.size());
    }

    private static List<Integer> normalizeInts(List<Integer> nums) {
        if (nums == null || nums.isEmpty()) return new ArrayList<>();
        List<Integer> out = new ArrayList<>(nums.size());
        for (Integer n : nums) {
            if (n != null) out.add(n);
        }
        return out;
    }
}
