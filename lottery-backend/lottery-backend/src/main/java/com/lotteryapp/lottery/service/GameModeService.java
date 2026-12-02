package com.lotteryapp.lottery.service;

import com.lotteryapp.lottery.dto.gamemode.DrawTimeSlotDto;

import com.lotteryapp.common.exception.BadRequestException;
import com.lotteryapp.common.exception.NotFoundException;
import com.lotteryapp.lottery.domain.gamemode.*;
import com.lotteryapp.lottery.domain.jurisdiction.Jurisdiction;
import com.lotteryapp.lottery.dto.common.ApiResponse;
import com.lotteryapp.lottery.dto.common.PageResponse;
import com.lotteryapp.lottery.dto.gamemode.request.*;
import com.lotteryapp.lottery.dto.gamemode.response.GameModeResponse;
import com.lotteryapp.lottery.dto.gamemode.response.SearchGameModesResponse;
import com.lotteryapp.lottery.repository.GameModeRepository;
import com.lotteryapp.lottery.repository.JurisdictionRepository;
import jakarta.transaction.Transactional;
import org.springframework.data.domain.*;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Service
@Transactional
public class GameModeService {

    private static final int MODE_KEY_MAX_LEN = 60;
    private static final Pattern NON_ALNUM = Pattern.compile("[^A-Z0-9]+");

    private final GameModeRepository gameModeRepository;
    private final JurisdictionRepository jurisdictionRepository;
    private final DrawScheduleService scheduleService;
    private final RuleChangeService changeService;
    private final com.lotteryapp.lottery.ingestion.IngestionService ingestionService;
    private final GameCatalogService catalogs;
    private final GameMergeService merges;
    private final GameRecordCleanupService cleanup;
    private final org.springframework.context.ApplicationEventPublisher events;
    private final org.springframework.transaction.PlatformTransactionManager transactions;
    private final HistoryImportService historyImports;

    public GameModeService(GameModeRepository gameModeRepository, JurisdictionRepository jurisdictionRepository,
            DrawScheduleService scheduleService, RuleChangeService changeService,
            com.lotteryapp.lottery.ingestion.IngestionService ingestionService, GameCatalogService catalogs,
            GameMergeService merges, GameRecordCleanupService cleanup,
            org.springframework.context.ApplicationEventPublisher events,
            org.springframework.transaction.PlatformTransactionManager transactions, HistoryImportService historyImports) {
        this.gameModeRepository = gameModeRepository;
        this.jurisdictionRepository = jurisdictionRepository;
        this.scheduleService = scheduleService;
        this.changeService = changeService;
        this.ingestionService = ingestionService;
        this.catalogs = catalogs; this.merges = merges; this.cleanup = cleanup; this.events = events;
        this.transactions = transactions;
        this.historyImports = historyImports;
    }

    @Transactional
    public ApiResponse<GameModeResponse> create(CreateGameModeRequest request) {
        if (request == null) throw new BadRequestException("Request body is required");

        String displayName = trimToNull(request.getDisplayName());
        if (displayName == null) throw new BadRequestException("displayName is required");
        if (request.getScope() == null) throw new BadRequestException("scope is required");

        List<GameMode> suggestions = gameModeRepository.findAll().stream()
                .filter(mode -> mode.getOwnership() == GameOwnership.OFFICIAL && mode.getLifecycle() == GameLifecycle.ACTIVE)
                .filter(mode -> mode.getScope() == GameScope.MULTI_STATE || mode.getJurisdiction().getCode()
                        .equalsIgnoreCase(Objects.toString(request.getJurisdictionCode(), "")))
                .filter(mode -> similar(displayName, mode.getDisplayName())).limit(5).toList();
        if (Boolean.TRUE.equals(request.getAcceptOfficialMatch())) {
            if (request.getOfficialGameId() == null) throw new BadRequestException("officialGameId is required when accepting a match");
            GameMode official = gameModeRepository.findById(request.getOfficialGameId())
                    .orElseThrow(() -> new NotFoundException("Official game not found"));
            if (official.getOwnership() != GameOwnership.OFFICIAL) throw new BadRequestException("Selected game is not official");
            official.requireAvailable();
            return ApiResponse.ok("Existing official game selected", toResponse(official));
        }
        if (!Boolean.TRUE.equals(request.getKeepManual()) && !suggestions.isEmpty())
            return ApiResponse.ok("Choose an official match or keep this as a manual game", null, null,
                    Map.of("matchDecisionRequired", true, "suggestions", suggestions.stream().map(this::toResponse).toList()));

        if (request.getDrawDays() == null || request.getDrawDays().isEmpty()) {
            throw new BadRequestException("drawDays is required");
        }

        GameScope scope = request.getScope();
        Jurisdiction jurisdiction = resolveJurisdictionForCreate(scope, request.getJurisdictionCode());

        String modeKey = generateUniqueModeKey(displayName, scope, jurisdiction == null ? null : jurisdiction.getCode());

        GameMode gm = GameMode.builder()
                .modeKey(modeKey)
                .displayName(displayName)
                .scope(scope)
                .jurisdiction(jurisdiction)
                .drawDays(EnumSet.copyOf(request.getDrawDays()))
                .status(GameModeStatus.UP_TO_DATE)
                .ownership(GameOwnership.MANUAL).setupStatus("MANUAL_SETUP_REQUIRED")
                .build();

        scheduleService.configure(gm, request.getDrawTimeSlots(), request.getDrawTimeLocal(), request.getDrawTimeZoneId());
        applyAvailability(gm, request.getAvailableStateCodes());
        gm.getManualFields().addAll(Set.of("displayName", "schedule"));
        GameMode saved = gameModeRepository.save(gm);
        return ApiResponse.ok("GameMode created", toResponse(saved));
    }

    @Transactional
    public ApiResponse<GameModeResponse> update(UpdateGameModeRequest request) {
        return applyUpdate(request, true);
    }

    private ApiResponse<GameModeResponse> applyUpdate(UpdateGameModeRequest request, boolean manual) {
        if (request == null) throw new BadRequestException("Request body is required");
        if (request.getId() == null) throw new BadRequestException("id is required");

        GameMode gm = changeService.activateDueForGame(request.getId());
        gm.requireAvailable();
        if (manual) gm.setInformationRetryAfter(null);
        Map<String, Object> before = scheduleSnapshot(gm);

        if (request.getDisplayName() != null) {
            if (manual) gm.getManualFields().add("displayName");
            String displayName = trimToNull(request.getDisplayName());
            if (displayName == null) throw new BadRequestException("displayName cannot be blank");
            gm.setDisplayName(displayName);
        }

        if (request.getScope() != null || request.getJurisdictionCode() != null) {
            GameScope scope = request.getScope() == null ? gm.getScope() : request.getScope();
            Jurisdiction jurisdiction = resolveJurisdictionForCreate(scope,
                    scope == GameScope.MULTI_STATE ? null : request.getJurisdictionCode() == null && gm.getJurisdiction() != null
                            ? gm.getJurisdiction().getCode() : request.getJurisdictionCode());
            gm.setScope(scope); gm.setJurisdiction(jurisdiction); gm.getManualFields().add("scope");
            if (scope == GameScope.STATE_ONLY) {
                gm.getAvailableStateCodes().clear(); gm.getAvailableStateCodes().add(jurisdiction.getCode());
            }
            if (gm.getOwnership() == GameOwnership.OFFICIAL) {
                String catalog = scope == GameScope.MULTI_STATE ? "MULTI" : jurisdiction.getCode();
                String identity = catalog + "." + GameIdentity.canonical(gm.getDisplayName());
                gameModeRepository.findByOfficialIdentity(identity).ifPresent(other -> {
                    if (!other.getId().equals(gm.getId())) throw new BadRequestException("An official game with this identity exists; use merge");
                });
                gm.setOfficialIdentity(identity); gm.setCatalogOwner(catalog);
            }
        }
        if (request.getDrawDays() != null || request.getDrawTimeLocal() != null || request.getDrawTimeZoneId() != null
                || request.getDrawTimeSlots() != null) {
            if (manual) gm.getManualFields().add("schedule");
        }
        if (request.getDrawDays() != null) {
            if (request.getDrawDays().isEmpty()) {
                throw new BadRequestException("drawDays cannot be empty");
            }
            gm.setDrawDays(EnumSet.copyOf(request.getDrawDays()));
        }

        scheduleService.configure(gm, request.getDrawTimeSlots(), request.getDrawTimeLocal(), request.getDrawTimeZoneId());
        applyAvailability(gm, request.getAvailableStateCodes());
        GameMode saved = gameModeRepository.save(gm);
        scheduleService.remapLegacyDraws(gm);
        if (request.getDrawScheduleHistory() != null) {
            var periods = new ArrayList<DrawSchedulePeriod>();
            for (var item : request.getDrawScheduleHistory()) {
                String slot = scheduleService.resolveSlot(gm, item.slotKey());
                if (item.startDate().isAfter(item.endDate())) throw new BadRequestException("Historical schedule start must precede its end");
                if (periods.stream().anyMatch(period -> period.getSlotKey().equals(slot)
                        && !item.startDate().isAfter(period.getEndDate()) && !item.endDate().isBefore(period.getStartDate())))
                    throw new BadRequestException("Historical schedule periods cannot overlap for the same time slot");
                DrawSchedulePeriod period = new DrawSchedulePeriod();
                period.setSlotKey(slot); period.setStartDate(item.startDate()); period.setEndDate(item.endDate());
                period.days(item.drawDays()); period.setSourceRef(item.sourceRef()); periods.add(period);
            }
            gm.getDrawScheduleHistory().clear(); gm.getDrawScheduleHistory().addAll(periods);
        }
        return ApiResponse.ok("GameMode updated", toResponse(saved), null,
                Map.of("changes", changedFields(before, scheduleSnapshot(saved))));
    }

    @Transactional
    public GameMode upsertFromSeed(
            String modeKey,
            String displayName,
            GameScope scope,
            String jurisdictionCode,
            Set<DrawDay> drawDays
    ) {
        String normalizedModeKey = trimToNull(modeKey);
        if (normalizedModeKey == null) throw new BadRequestException("modeKey is required");
        normalizedModeKey = normalizedModeKey.toUpperCase(Locale.ROOT);

        final String modeKeyForMsg = normalizedModeKey;

        String normalizedDisplayName = trimToNull(displayName);
        if (normalizedDisplayName == null) {
            throw new BadRequestException("displayName is required (modeKey=" + modeKeyForMsg + ")");
        }

        if (scope == null) throw new BadRequestException("scope is required (modeKey=" + modeKeyForMsg + ")");

        if (drawDays == null || drawDays.isEmpty()) {
            throw new BadRequestException("drawDays is required (modeKey=" + modeKeyForMsg + ")");
        }

        Jurisdiction jurisdiction = null;
        if (scope == GameScope.MULTI_STATE) {
            if (trimToNull(jurisdictionCode) != null) {
                throw new BadRequestException("jurisdictionCode must be null for MULTI_STATE (modeKey=" + modeKeyForMsg + ")");
            }
        } else {
            String code = normalizeState(jurisdictionCode);
            if (code == null) {
                throw new BadRequestException("jurisdictionCode is required for STATE_ONLY (modeKey=" + modeKeyForMsg + ")");
            }

            final String codeForMsg = code;

            jurisdiction = jurisdictionRepository.findByCodeIgnoreCase(code)
                    .orElseThrow(() -> new BadRequestException(
                            "Unknown jurisdictionCode=" + codeForMsg + " (modeKey=" + modeKeyForMsg + ")"
                    ));

            if (!jurisdiction.isEnabled()) {
                throw new BadRequestException("jurisdictionCode is disabled: " + codeForMsg + " (modeKey=" + modeKeyForMsg + ")");
            }
        }

        GameMode existing = gameModeRepository.findByModeKeyIgnoreCase(normalizedModeKey).orElse(null);
        if (existing != null) existing = changeService.activateDueForGame(existing.getId());

        if (existing == null) {
            GameMode created = GameMode.builder()
                    .modeKey(normalizedModeKey)
                    .displayName(normalizedDisplayName)
                    .scope(scope)
                    .jurisdiction(jurisdiction)
                    .drawDays(EnumSet.copyOf(drawDays))
                    .status(GameModeStatus.UP_TO_DATE)
                    .ownership(GameOwnership.OFFICIAL)
                    .catalogOwner(scope == GameScope.MULTI_STATE ? "MULTI" : jurisdiction.getCode())
                    .officialIdentity((scope == GameScope.MULTI_STATE ? "MULTI" : jurisdiction.getCode())
                            + "." + GameIdentity.canonical(normalizedDisplayName))
                    .setupStatus("WAITING_FOR_SETUP")
                    .build();
            return gameModeRepository.save(created);
        }

        // Don’t let seed silently mutate these
        if (existing.getManualFields().contains("scope")) return existing;
        if (existing.getScope() != scope) {
            throw new BadRequestException("Seed scope mismatch for modeKey=" + modeKeyForMsg
                    + " (db=" + existing.getScope() + ", seed=" + scope + ")");
        }

        String dbJurisdiction = existing.getJurisdiction() == null ? null : existing.getJurisdiction().getCode();
        String seedJurisdiction = jurisdiction == null ? null : jurisdiction.getCode();
        if (!Objects.equals(
                dbJurisdiction == null ? null : dbJurisdiction.toUpperCase(Locale.ROOT),
                seedJurisdiction == null ? null : seedJurisdiction.toUpperCase(Locale.ROOT)
        )) {
            throw new BadRequestException("Seed jurisdiction mismatch for modeKey=" + modeKeyForMsg
                    + " (db=" + dbJurisdiction + ", seed=" + seedJurisdiction + ")");
        }

        // Allowed updates
        if (existing.getDisplayName() == null || existing.getDisplayName().isBlank()) {
            existing.setDisplayName(normalizedDisplayName);
        }
        if (existing.getDrawDays().isEmpty()) existing.setDrawDays(EnumSet.copyOf(drawDays));

        if (existing.getStatus() == null) existing.setStatus(GameModeStatus.UP_TO_DATE);

        return gameModeRepository.save(existing);
    }


    @Transactional
    public ApiResponse<Void> delete(DeleteGameModeRequest request) {
        if (request == null) throw new BadRequestException("Request body is required");
        if (request.getId() == null) throw new BadRequestException("id is required");

        GameMode gm = gameModeRepository.findLockedById(request.getId())
                .orElseThrow(() -> new NotFoundException("GameMode not found"));

        cleanup.delete(gm);
        return ApiResponse.ok("GameMode deleted", null);
    }

    public ApiResponse<GameModeResponse> detail(GetGameModeDetailRequest request) {
        if (request == null) throw new BadRequestException("Request body is required");
        if (request.getId() == null) throw new BadRequestException("id is required");

        GameMode gm = changeService.activateDueForGame(request.getId());

        return ApiResponse.ok("GameMode loaded", toResponse(gm));
    }

    public ApiResponse<List<GameModeResponse>> listByState(ListGameModesByStateRequest request) {
        if (request == null) throw new BadRequestException("Request body is required");

        String stateCode = normalizeState(request.getStateCode());
        if (stateCode == null) throw new BadRequestException("stateCode is required");
        catalogs.register(stateCode);
        events.publishEvent(new GameDiscoveryRequested(stateCode));

        List<GameMode> modes = gameModeRepository.findAvailableForState(stateCode);
        List<GameModeResponse> items = modes.stream().map(mode -> changeService.activateDueForGame(mode.getId()))
                .map(this::toResponse).collect(Collectors.toList());
        return ApiResponse.ok("GameModes loaded", items);
    }

    public SearchGameModesResponse search(SearchGameModesRequest request) {
        if (request == null) request = new SearchGameModesRequest();

        int page = request.getPage();
        int size = request.getSize();
        if (page < 0) throw new BadRequestException("page must be >= 0");
        if (size < 1 || size > 200) throw new BadRequestException("size must be between 1 and 200");

        Pageable pageable = PageRequest.of(page, size, Sort.by(Sort.Order.asc("displayName")));

        String q = trimToNull(request.getQuery());
        String stateCode = normalizeState(request.getStateCode());

        Page<GameMode> result = gameModeRepository.search(q, request.getScope(), stateCode, pageable);

        List<GameModeResponse> items = result.getContent().stream()
                .map(mode -> changeService.activateDueForGame(mode.getId()))
                .map(this::toResponse)
                .collect(Collectors.toList());

        PageResponse.PageMeta meta = PageResponse.PageMeta.builder()
                .pageNumber(result.getNumber())
                .pageSize(result.getSize())
                .totalElements(result.getTotalElements())
                .totalPages(result.getTotalPages())
                .hasNext(result.hasNext())
                .hasPrevious(result.hasPrevious())
                .sort("displayName,asc")
                .build();

        PageResponse<GameModeResponse> pageResponse = PageResponse.<GameModeResponse>builder()
                .message("GameModes loaded")
                .items(items)
                .meta(meta)
                .build();

        return SearchGameModesResponse.builder()
                .results(pageResponse)
                .build();
    }

    // ---------------- helpers ----------------

    private Jurisdiction resolveJurisdictionForCreate(GameScope scope, String jurisdictionCode) {
        if (scope == GameScope.MULTI_STATE) {
            if (trimToNull(jurisdictionCode) != null) {
                throw new BadRequestException("jurisdictionCode must be null for MULTI_STATE");
            }
            return null;
        }

        // STATE_ONLY:
        String code = normalizeState(jurisdictionCode);
        if (code == null) throw new BadRequestException("jurisdictionCode is required for STATE_ONLY");

        Jurisdiction j = jurisdictionRepository.findByCodeIgnoreCase(code)
                .orElseThrow(() -> new BadRequestException("Unknown jurisdictionCode"));

        if (!j.isEnabled()) {
            throw new BadRequestException("jurisdictionCode is disabled");
        }

        return j;
    }

    private GameModeResponse toResponse(GameMode gm) {
        DrawScheduleService.ScheduledDraw next = scheduleService.next(gm);
        return GameModeResponse.builder()
                .id(gm.getId())
                .historyImport(historyImports.peek(gm.getId()))
                .drawScheduleHistory(gm.getDrawScheduleHistory().stream().map(period ->
                        new com.lotteryapp.lottery.dto.gamemode.DrawSchedulePeriodDto(period.getSlotKey(), period.getStartDate(),
                                period.getEndDate(), period.days(), period.getSourceRef())).toList())
                .ownership(gm.getOwnership()).lifecycle(gm.getLifecycle()).setupStatus(gm.getSetupStatus())
                .lastInformationCheckAt(gm.getLastInformationCheckAt()).informationCheckError(gm.getInformationCheckError())
                .informationCheckDetails(GameInformationCheckState.details(gm))
                .pendingOfficialInfoJson(gm.getPendingOfficialInfoJson())
                .modeKey(gm.getModeKey())
                .displayName(gm.getDisplayName())
                .scope(gm.getScope())
                .jurisdictionCode(gm.getJurisdiction() != null ? gm.getJurisdiction().getCode() : null)
                .rulesId(gm.getRules() != null ? gm.getRules().getId() : null)
                .tierRangeStartDate(gm.getTierRangeStartDate())
                .tierRangeEndDate(gm.getTierRangeEndDate())
                .drawDays(gm.getDrawDays() == null ? Collections.emptySet() : new HashSet<>(gm.getDrawDays()))
                .nextDrawDate(next == null ? null : next.drawDate())
                .drawTimeLocal(gm.getDrawTimeLocal())
                .drawTimeZoneId(gm.getDrawTimeZoneId())
                .latestDrawDate(gm.getLatestDrawDate()).latestDrawSlot(gm.getLatestDrawSlot())
                .stateAvailabilityKnown(gm.getScope() == GameScope.STATE_ONLY || !gm.getAvailableStateCodes().isEmpty())
                .latestWhiteWinningCsv(gm.getLatestWhiteWinningCsv())
                .latestRedWinningCsv(gm.getLatestRedWinningCsv())
                .latestJackpotAmount(gm.getLatestJackpotAmount())
                .latestCashValue(gm.getLatestCashValue())
                .drawTimeSlots(scheduleService.slots(gm))
                .availableStateCodes(new HashSet<>(gm.getAvailableStateCodes()))
                .formatVersion(gm.getFormatVersion())
                .nextDraw(next)
                .status(gm.getStatus())
                .build();
    }

    private String generateUniqueModeKey(String displayName, GameScope scope, String jurisdictionCode) {
        String base = normalizeToModeKey(displayName);

        if (scope == GameScope.STATE_ONLY && jurisdictionCode != null && !jurisdictionCode.isBlank()) {
            String prefix = normalizeToModeKey(jurisdictionCode);
            if (!base.startsWith(prefix + "_")) {
                base = prefix + "_" + base;
            }
        }

        base = truncate(base, MODE_KEY_MAX_LEN);
        if (!gameModeRepository.existsByModeKeyIgnoreCase(base)) return base;

        // add suffix _2, _3, ...
        for (int i = 2; i <= 999; i++) {
            String suffix = "_" + i;
            String candidate = truncate(base, MODE_KEY_MAX_LEN - suffix.length()) + suffix;
            if (!gameModeRepository.existsByModeKeyIgnoreCase(candidate)) {
                return candidate;
            }
        }

        throw new BadRequestException("Unable to generate unique modeKey");
    }

    @Transactional(Transactional.TxType.NOT_SUPPORTED)
    public ApiResponse<List<GameModeResponse>> refreshCatalog(ListGameModesByStateRequest _request) {
        List<Long> ids = catalogs.refresh(_request.getStateCode(), true);
        events.publishEvent(new GameDiscoveryRequested(_request.getStateCode()));
        if (ids.isEmpty()) {
            ids = new org.springframework.transaction.support.TransactionTemplate(transactions).execute(tx ->
                    gameModeRepository.findAvailableForState(_request.getStateCode()).stream().map(GameMode::getId).toList());
        }
        List<Long> selectedIds = ids;
        List<GameModeResponse> refreshed = new org.springframework.transaction.support.TransactionTemplate(transactions).execute(tx ->
                selectedIds.stream().map(id -> {
                    GetGameModeDetailRequest request = new GetGameModeDetailRequest(); request.setId(id);
                    return detail(request).getData();
                }).toList());
        return ApiResponse.ok("Official games refreshed", refreshed);
    }

    private boolean similar(String name, String official) {
        String left = GameIdentity.canonical(name).replace("_", ""), right = GameIdentity.canonical(official).replace("_", "");
        if (left.equals(right)) return true;
        if (Math.min(left.length(), right.length()) < 4) return false;
        if (left.startsWith(right) || right.startsWith(left)) return true;
        int[] previous = new int[right.length() + 1];
        for (int j = 0; j < previous.length; j++) previous[j] = j;
        for (int i = 1; i <= left.length(); i++) {
            int[] current = new int[right.length() + 1]; current[0] = i;
            for (int j = 1; j <= right.length(); j++) current[j] = Math.min(Math.min(current[j - 1] + 1, previous[j] + 1),
                    previous[j - 1] + (left.charAt(i - 1) == right.charAt(j - 1) ? 0 : 1));
            previous = current;
        }
        return previous[right.length()] <= Math.max(1, Math.min(left.length(), right.length()) / 4);
    }

    public ApiResponse<Map<String, Object>> merge(MergeGamesRequest request) {
        return ApiResponse.ok("Manual game merged into official game", merges.merge(request.manualGameId(), request.officialGameId()));
    }
    public ApiResponse<List<com.lotteryapp.lottery.domain.gamemode.GameLifecycleNotice>> notices() {
        return ApiResponse.ok("Game lifecycle notices loaded", merges.notices());
    }
    public ApiResponse<Map<String, Object>> cleanupNotice(CleanupGameNoticeRequest request) {
        return ApiResponse.ok("Game notice cleanup completed", merges.cleanupNotice(request.noticeId()));
    }
    @Transactional(Transactional.TxType.NOT_SUPPORTED)
    public ApiResponse<?> catalogStatus(ListGameModesByStateRequest request) {
        return ApiResponse.ok("Catalog check status loaded", catalogs.status(request.getStateCode()));
    }


    public void applySeedDetails(String _modeKey,
            List<DrawTimeSlotDto> _slots, Set<String> _states) {
        GameMode mode = gameModeRepository.findByModeKeyIgnoreCase(_modeKey)
                .orElseThrow(() -> new NotFoundException("Seed game not found"));
        mode = changeService.activateDueForGame(mode.getId());
        if (mode.getDrawTimeSlots().isEmpty() && _slots != null && !_slots.isEmpty()) {
            scheduleService.configure(mode, _slots, null, null);
            scheduleService.remapLegacyDraws(mode);
        }
        if (mode.getAvailableStateCodes().isEmpty()) applyAvailability(mode, _states);
    }

    public ApiResponse<GameModeResponse> refreshSchedule(GetGameModeDetailRequest _request) {
        GameMode mode = changeService.activateDueForGame(_request.getId());
        Map<String, Object> before = scheduleSnapshot(mode);
        String state = mode.getScope() == GameScope.MULTI_STATE ? "MULTI" : mode.getJurisdiction().getCode();
        var official = ingestionService.ingestSchedule(mode.getId(), state);
        GameInformationCheckState.scheduleSucceeded(mode);
        UpdateGameModeRequest update = new UpdateGameModeRequest();
        update.setId(mode.getId());
        if (official.getDrawDays() != null && !official.getDrawDays().isEmpty()) {
            EnumSet<DrawDay> days = EnumSet.noneOf(DrawDay.class);
            for (String day : official.getDrawDays()) {
                try {
                    days.add(DrawDay.valueOf(day.trim().toUpperCase(Locale.ROOT)));
                } catch (IllegalArgumentException exception) {
                    throw new BadRequestException("Official schedule contains an unknown draw day");
                }
            }
            update.setDrawDays(days);
        }
        update.setDrawTimeSlots(official.getDrawTimeSlots());
        List<String> unapplied = new ArrayList<>();
        var candidateTime = official.getDrawTimeLocal() == null ? mode.getDrawTimeLocal() : official.getDrawTimeLocal();
        var candidateZone = official.getDrawTimeZoneId() == null ? mode.getDrawTimeZoneId() : official.getDrawTimeZoneId();
        if (candidateTime != null && candidateZone != null && !candidateZone.isBlank()) {
            update.setDrawTimeLocal(official.getDrawTimeLocal());
            update.setDrawTimeZoneId(official.getDrawTimeZoneId());
        } else {
            if (official.getDrawTimeLocal() != null) unapplied.add("drawTimeLocal");
            if (official.getDrawTimeZoneId() != null) unapplied.add("drawTimeZoneId");
        }
        if (mode.getManualFields().contains("schedule")) {
            List<DrawTimeSlotDto> savedSlots = scheduleService.slots(mode);
            List<DrawTimeSlotDto> proposedSlots = savedSlots;
            boolean completeComparison = false;
            if (update.getDrawTimeSlots() != null && !update.getDrawTimeSlots().isEmpty()) {
                proposedSlots = update.getDrawTimeSlots();
                completeComparison = proposedSlots.stream().allMatch(slot -> slot.drawDays() != null && !slot.drawDays().isEmpty()
                        && slot.drawTimeLocal() != null && slot.drawTimeZoneId() != null);
            } else if (savedSlots.size() == 1 && DrawTimeSlot.DEFAULT.equals(savedSlots.get(0).slotKey())) {
                DrawTimeSlotDto saved = savedSlots.get(0);
                completeComparison = update.getDrawDays() != null && update.getDrawTimeLocal() != null && update.getDrawTimeZoneId() != null;
                proposedSlots = List.of(new DrawTimeSlotDto(saved.slotKey(), saved.label(),
                        update.getDrawDays() == null ? saved.drawDays() : update.getDrawDays(),
                        update.getDrawTimeLocal() == null ? saved.drawTimeLocal() : update.getDrawTimeLocal(),
                        update.getDrawTimeZoneId() == null ? saved.drawTimeZoneId() : update.getDrawTimeZoneId()));
            } else {
                if (update.getDrawDays() != null) unapplied.add("drawDays");
                if (update.getDrawTimeLocal() != null) unapplied.add("drawTimeLocal");
                if (update.getDrawTimeZoneId() != null) unapplied.add("drawTimeZoneId");
            }
            boolean conflict = GameInformationProposals.recordSchedule(mode, savedSlots, proposedSlots, completeComparison);
            Map<String, Object> metadata = new LinkedHashMap<>();
            metadata.put("manualOverrideRetained", true); metadata.put("scheduleConflict", conflict);
            metadata.put("scheduleComparisonComplete", completeComparison);
            metadata.put("ingestion", official.getMeta());
            if (!unapplied.isEmpty()) metadata.put("unappliedFields", unapplied.stream().distinct().toList());
            return ApiResponse.ok("Official schedule retrieved; manual schedule retained", toResponse(mode), null,
                    metadata);
        }
        ApiResponse<GameModeResponse> response = applyUpdate(update, false);
        GameInformationCheckState.scheduleSucceeded(mode);
        GameInformationProposals.clear(mode, "schedule");
        response.setData(toResponse(mode));
        Map<String, Object> metadata = new LinkedHashMap<>(response.getMeta() == null ? Map.of() : response.getMeta());
        metadata.put("ingestion", official.getMeta());
        if (!unapplied.isEmpty()) metadata.put("unappliedFields", unapplied);
        response.setMeta(metadata);
        changeService.recordInformationChange(mode, changedFields(before, scheduleSnapshot(mode)));
        return response;
    }

    private Map<String, Object> scheduleSnapshot(GameMode _mode) {
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("displayName", _mode.getDisplayName());
        snapshot.put("drawDays", _mode.getDrawDays() == null ? Set.of() : new HashSet<>(_mode.getDrawDays()));
        snapshot.put("drawTimeLocal", _mode.getDrawTimeLocal());
        snapshot.put("drawTimeZoneId", _mode.getDrawTimeZoneId());
        snapshot.put("drawTimeSlots", scheduleService.slots(_mode));
        return snapshot;
    }

    private Map<String, Object> changedFields(Map<String, Object> _before, Map<String, Object> _after) {
        Map<String, Object> differences = new LinkedHashMap<>();
        _after.forEach((field, value) -> {
            if (!Objects.equals(_before.get(field), value)) {
                Map<String, Object> change = new LinkedHashMap<>();
                change.put("old", _before.get(field));
                change.put("new", value);
                differences.put(field, change);
            }
        });
        return differences;
    }

    private void applyAvailability(GameMode _mode, Set<String> _states) {
        if (_states == null) return;
        Set<String> normalized = new HashSet<>();
        for (String state : _states) {
            String code = normalizeState(state);
            if (code == null || !jurisdictionRepository.existsById(code)) {
                throw new BadRequestException("Unknown available state: " + state);
            }
            normalized.add(code);
        }
        _mode.getAvailableStateCodes().clear();
        if (_mode.getScope() == GameScope.STATE_ONLY && !normalized.isEmpty()
                && !normalized.equals(Set.of(_mode.getJurisdiction().getCode()))) {
            throw new BadRequestException("State-only availability must match the game's jurisdiction");
        }
        _mode.getAvailableStateCodes().addAll(normalized);
    }

    private static String normalizeToModeKey(String input) {
        String s = trimToNull(input);
        if (s == null) return "GAME";
        s = s.toUpperCase(Locale.ROOT);
        s = NON_ALNUM.matcher(s).replaceAll("_");
        s = s.replaceAll("_+", "_");
        s = s.replaceAll("^_+", "").replaceAll("_+$", "");
        if (s.isBlank()) return "GAME";
        return s;
    }

    private static String truncate(String s, int maxLen) {
        if (s.length() <= maxLen) return s;
        return s.substring(0, maxLen);
    }

    private static String normalizeState(String stateCode) {
        String s = trimToNull(stateCode);
        return (s == null) ? null : s.toUpperCase(Locale.ROOT);
    }

    private static String trimToNull(String s) {
        if (s == null) return null;
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }
}
