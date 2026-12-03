package com.lotteryapp.lottery.service;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;
import com.lotteryapp.common.exception.*;
import com.lotteryapp.lottery.domain.gamemode.*;
import com.lotteryapp.lottery.dto.common.ApiResponse;
import com.lotteryapp.lottery.dto.rules.request.*;
import com.lotteryapp.lottery.dto.rules.response.RulesResponse;
import com.lotteryapp.lottery.ingestion.IngestionService;
import com.lotteryapp.lottery.ingestion.model.IngestedRules;
import com.lotteryapp.lottery.repository.GameModeRepository;
import com.lotteryapp.lottery.seed.model.GameModesSeedFile;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.LocalDate;
import java.util.*;

@Service
@RequiredArgsConstructor
@Transactional
public class RulesService {
    private final GameModeRepository gameModeRepository;
    private final IngestionService ingestionService;
    private final NumberBallService numberBallService;
    private final RuleChangeService changeService;
    private final RulesReadinessService readiness;
    private final JsonMapper mapper = JsonMapper.builder()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();

    public ApiResponse<RulesResponse> create(CreateRulesRequest _request) {
        if (_request == null) throw new BadRequestException("Request body is required");
        GameMode mode = loadMode(_request.getGameModeId());
        if (mode.getRules() != null) throw new BadRequestException("Rules already exist. Use update.");
        IngestedRules input = mapper.convertValue(_request, IngestedRules.class);
        boolean manual = hasFields(input);
        if (!manual) input = ingest(mode);
        RulesDefinition definition = RulesDefinition.merge(input, null).validated();
        if (definition.formatStartDate() != null
                && definition.formatStartDate().isAfter(LocalDate.now(RuleChangeService.zoneFor(mode)))) {
            RuleChange pending = changeService.schedule(mode, definition, !manual);
            return ApiResponse.ok("Initial rules scheduled", null, null,
                    Map.of("ruleChange", changeService.response(pending), "rulesChanged", false));
        }
        Rules rules = new Rules();
        definition.applyTo(rules);
        dateEvidence(rules, input, manual);
        mode.setRules(rules);
        if (manual) {
            mode.getManualFields().add("rules");
            if (input.getFormatStartDate() != null) mode.getManualFields().add("formatStartDate");
        }
        mode.setFormatVersion(mode.getFormatVersion() + 1);
        gameModeRepository.saveAndFlush(mode);
        numberBallService.initializeForGameMode(mode);
        GameInformationCheckState.rulesSucceeded(mode);
        return ApiResponse.ok("Rules created", response(mode), null,
                Map.of("rulesChanged", true, "diff", definition.differences(null)));
    }

    public ApiResponse<RulesResponse> update(UpdateRulesRequest _request) {
        if (_request == null) throw new BadRequestException("Request body is required");
        GameMode mode = loadMode(_request.getGameModeId());
        if (mode.getRules() == null) throw new BadRequestException("Rules do not exist. Use create.");
        RulesDefinition current = RulesDefinition.from(mode.getRules()).validated();
        IngestedRules input = mapper.convertValue(_request, IngestedRules.class);
        boolean manual = hasFields(input);
        if (!manual) input = ingest(mode);
        RulesDefinition next = RulesDefinition.merge(input, current).validated();
        Map<String, Object> differences = next.differences(current);
        if (differences.isEmpty()) {
            if (!manual) retainRuleProposals(mode, current, next, input);
            GameInformationCheckState.rulesSucceeded(mode);
            return ApiResponse.ok("Rules already up to date", response(mode), null, Map.of("rulesChanged", false));
        }
        if (differences.keySet().equals(Set.of("winningConditions")) && (manual || !mode.getManualFields().contains("rules"))) {
            changeService.schedule(mode, next, !manual);
            return ApiResponse.ok("Winning conditions updated without resetting draw history", response(mode), null,
                    Map.of("historyDeleted", false, "rulesChanged", false, "winningConditionsChanged", true));
        }
        if (current.formatStartDate() == null && next.formatStartDate() != null
                && !next.formatStartDate().isAfter(LocalDate.now(RuleChangeService.zoneFor(mode)))
                && differences.size() == 1 && differences.containsKey("formatStartDate")) {
            mode.getRules().setFormatStartDate(next.formatStartDate());
            if (manual) mode.getManualFields().add("formatStartDate");
            dateEvidence(mode.getRules(), input, manual);
            mode.setInformationRetryAfter(null);
            GameInformationCheckState.rulesSucceeded(mode);
            gameModeRepository.saveAndFlush(mode);
            Map<String, Object> metadata = new LinkedHashMap<>();
            metadata.put("rulesChanged", false); metadata.put("ruleStartDateCompleted", true);
            metadata.put("historyDeleted", false); metadata.put("diff", differences);
            if (input.getMeta() != null) metadata.put("ingestion", input.getMeta());
            return ApiResponse.ok("Missing rule-format start date completed", response(mode), null, metadata);
        }
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("rulesChanged", false);
        meta.put("diff", differences);
        boolean announcedFormat = !manual && Boolean.TRUE.equals(input.getConfirmedFormatChange())
                && input.getFormatStartDate() != null && (current.formatStartDate() == null
                    || input.getFormatStartDate().isAfter(current.formatStartDate()));
        if (!manual && !announcedFormat) {
            retainRuleProposals(mode, current, next, input);
            GameInformationCheckState.rulesSucceeded(mode);
            var conflicts = GameInformationProposals.responses(mode).stream()
                    .filter(row -> Set.of("rules", "formatStartDate").contains(row.field())).toList();
            boolean prompt = conflicts.stream().anyMatch(com.lotteryapp.lottery.dto.gamemode.response.GameFieldConflictResponse::promptEligible);
            meta.put("conflict", prompt); meta.put("fieldConflicts", conflicts);
            meta.put("manualOverrideRetained", !prompt); meta.put("officialChangeUnconfirmed", true);
            if (prompt && input.getFormatStartDate() == null) meta.put("effectiveDateRequired", true);
            return ApiResponse.ok(prompt ? "Official rules differ and require review" : "Retained rule decision preserved", response(mode), null, meta);
        }
        if (input.getFormatStartDate() == null) {
            meta.put("effectiveDateRequired", true);
            return ApiResponse.ok("A changed format requires its effective date", response(mode), null, meta);
        }
        if (current.formatStartDate() != null && next.formatStartDate().isBefore(current.formatStartDate())) {
            throw new BadRequestException("A new format cannot start before the active format");
        }
        if (manual) {
            String token = confirmationToken(mode, next);
            if (!Boolean.TRUE.equals(_request.getConfirmHistoryDeletion())
                    || !token.equals(_request.getConfirmationToken())) {
                meta.put("confirmationRequired", true);
                meta.put("confirmationToken", token);
                meta.put("warning", "This change permanently deletes previous draw history and tier statistics. "
                        + "Existing batches will be marked Invalid — Rules Changed.");
                return ApiResponse.ok("Confirm this number-rule change", response(mode), null, meta);
            }
        }
        RuleChange change = changeService.schedule(mode, next, !manual);
        if (change.getStatus() == RuleChange.Status.APPLIED) dateEvidence(mode.getRules(), input, manual);
        meta.put("ruleChange", changeService.response(change));
        meta.put("rulesChanged", change.getStatus() == RuleChange.Status.APPLIED);
        return ApiResponse.ok(change.getStatus() == RuleChange.Status.APPLIED
                ? "New rules activated" : "New rules scheduled", response(mode), null, meta);
    }

    public ApiResponse<com.lotteryapp.lottery.dto.rules.response.RulesReadinessResponse> readiness(Long gameModeId) {
        return ApiResponse.ok("Rule readiness loaded", readiness.inspect(loadMode(gameModeId).getRules()));
    }

    public ApiResponse<RulesResponse> updateWinningConditions(UpdateWinningConditionsRequest request) {
        GameMode mode = loadMode(request.gameModeId());
        mode.requireAvailable();
        if (mode.getRules() == null) throw new BadRequestException("Create ticket-format rules first");
        var current = com.lotteryapp.lottery.domain.batch.generator.TicketGenerationRules.definition(mode.getRules()).validated();
        var next = new RulesDefinition(current.formatStartDate(), current.whiteMin(), current.whiteMax(), current.whitePickCount(),
                current.whiteOrdered(), current.whiteAllowRepeats(), current.redMin(), current.redMax(), current.redPickCount(),
                current.redOrdered(), current.redAllowRepeats(), current.supportedPlayTypes(), request.winningConditions().stream().map(WinningConditionRequest::toCondition).toList()).validated();
        if (request.prizeReferenceUrl() != null) {
            try {
                var url = java.net.URI.create(request.prizeReferenceUrl());
                if (!Set.of("http", "https").contains(url.getScheme()) || url.getHost() == null) throw new IllegalArgumentException();
                mode.setPrizeReferenceUrl(url.toString());
            } catch (IllegalArgumentException error) { throw new BadRequestException("prizeReferenceUrl must be an HTTP or HTTPS URL"); }
        }
        changeService.schedule(mode, next, false);
        return ApiResponse.ok("Winning conditions updated without resetting draw history", response(mode), null,
                Map.of("historyDeleted", false, "readiness", readiness.inspect(mode.getRules())));
    }

    public ApiResponse<RulesResponse> detail(GetRulesDetailRequest _request) {
        if (_request == null) throw new BadRequestException("Request body is required");
        GameMode mode = loadMode(_request.getGameModeId());
        if (mode.getRules() == null) throw new NotFoundException("No active rules for this game");
        return ApiResponse.ok("Rules loaded", response(mode));
    }

    private void retainRuleProposals(GameMode mode, RulesDefinition current, RulesDefinition next, IngestedRules input) {
        var differences = new LinkedHashMap<>(next.differences(current)); differences.remove("formatStartDate");
        if (!differences.isEmpty() || mode.getManualFields().contains("rules") || GameInformationProposals.read(mode).containsKey("rules")) {
            GameInformationProposals.record(mode, "rules", current, differences.isEmpty() ? current : next, completeRuleInput(input));
            Map<String, Object> evidence = new LinkedHashMap<>();
            evidence.put("effectiveDateKnown", input.getFormatStartDate() != null);
            if (input.getFormatStartDate() != null) evidence.put("officialEffectiveDate", input.getFormatStartDate().toString());
            if (input.getSourceId() != null) evidence.put("officialSourceId", input.getSourceId());
            GameInformationProposals.annotate(mode, "rules", evidence);
        }
        if (input.getFormatStartDate() != null && (!Objects.equals(current.formatStartDate(), input.getFormatStartDate())
                || mode.getManualFields().contains("formatStartDate") || GameInformationProposals.read(mode).containsKey("formatStartDate"))) {
            GameInformationProposals.record(mode, "formatStartDate", current.formatStartDate(), input.getFormatStartDate());
            if (input.getSourceId() != null) GameInformationProposals.annotate(mode, "formatStartDate", Map.of("officialSourceId", input.getSourceId()));
        }
    }

    private boolean completeRuleInput(IngestedRules input) {
        return input.getWhiteMin() != null && input.getWhiteMax() != null && input.getWhitePickCount() != null
                && input.getWhiteOrdered() != null && input.getWhiteAllowRepeats() != null && input.getRedPickCount() != null
                && (input.getRedPickCount() == 0 || input.getRedMin() != null && input.getRedMax() != null
                    && input.getRedOrdered() != null && input.getRedAllowRepeats() != null)
                && input.getSupportedPlayTypes() != null && input.getWinningConditions() != null;
    }

    public ApiResponse<RulesResponse> resolveOfficialConflict(com.lotteryapp.lottery.dto.gamemode.request.GameFieldConflictRequest request) {
        GameMode mode = loadMode(request.gameModeId()); mode.requireAvailable();
        var proposal = GameInformationProposals.require(mode, request.field(), request.expectedRevision());
        RulesDefinition current = RulesDefinition.from(mode.getRules()).validated();
        IngestedRules input = new IngestedRules();
        boolean manualDate = false;
        if (request.field().equals("formatStartDate")) input.setFormatStartDate(LocalDate.parse(proposal.get("official").toString()));
        else {
            input = mapper.convertValue(proposal.get("official"), IngestedRules.class);
            var numberDifferences = new LinkedHashMap<>(RulesDefinition.merge(input, current).validated().differences(current));
            numberDifferences.remove("formatStartDate");
            if (numberDifferences.isEmpty()) {
                mode.getManualFields().remove("rules"); GameInformationProposals.clear(mode, "rules");
                return ApiResponse.ok("Matching official number rules selected", response(mode));
            }
            if (numberDifferences.keySet().equals(Set.of("winningConditions"))) {
                input.setFormatStartDate(current.formatStartDate());
                var target = RulesDefinition.merge(input, current).validated();
                changeService.schedule(mode, target, true);
                mode.getManualFields().remove("rules"); GameInformationProposals.clear(mode, "rules");
                return ApiResponse.ok("Official winning conditions selected without resetting history", response(mode), null, Map.of("historyDeleted", false));
            }
            LocalDate effective = proposal.get("officialEffectiveDate") == null ? null
                    : LocalDate.parse(proposal.get("officialEffectiveDate").toString());
            if (!Boolean.TRUE.equals(proposal.get("effectiveDateKnown"))) {
                effective = request.effectiveDate(); manualDate = true;
            }
            if (effective == null) throw new BadRequestException("An effectiveDate is required to apply the retained official number rules");
            input.setFormatStartDate(effective);
        }
        RulesDefinition target = RulesDefinition.merge(input, current).validated();
        var differences = target.differences(current);
        if (differences.isEmpty()) {
            mode.getManualFields().remove(request.field()); GameInformationProposals.clear(mode, request.field());
            return ApiResponse.ok("Matching official rules selected", response(mode));
        }
        String token = confirmationToken(mode, target);
        if (!Boolean.TRUE.equals(request.confirmHistoryDeletion()) || !token.equals(request.confirmationToken())) {
            Map<String, Object> metadata = new LinkedHashMap<>();
            metadata.put("confirmationRequired", true); metadata.put("confirmationToken", token);
            metadata.put("field", request.field()); metadata.put("diff", differences);
            metadata.put("warning", "Applying these rules permanently deletes previous draw history and tier statistics and invalidates existing batches");
            return ApiResponse.ok("Confirm using these official rules", response(mode), null, metadata);
        }
        RuleChange change = changeService.schedule(mode, target, true,
                request.field().equals("formatStartDate") ? Set.of("formatStartDate") : null);
        change.setManualStartDateOverride(manualDate);
        if (change.getStatus() == RuleChange.Status.APPLIED) {
            if (manualDate) mode.getManualFields().add("formatStartDate");
            if (proposal.get("officialSourceId") instanceof Number source) input.setSourceId(source.longValue());
            dateEvidence(mode.getRules(), input, manualDate);
        } else GameInformationProposals.retain(mode, request.field(), com.lotteryapp.lottery.domain.draw.ConflictDecision.DISMISSED, request.expectedRevision());
        return ApiResponse.ok(change.getStatus() == RuleChange.Status.APPLIED ? "Official rules selected" : "Official rules scheduled",
                response(mode), null, Map.of("ruleChange", changeService.response(change), "rulesChanged", change.getStatus() == RuleChange.Status.APPLIED));
    }

    public ApiResponse<RulesResponse> upsertForSeed(Long _gameModeId, GameModesSeedFile.RulesSeed _seed) {
        GameMode mode = loadMode(_gameModeId);
        if (mode.getRules() != null) {
            return ApiResponse.ok("Existing rules retained", response(mode), null, Map.of("used", "DB"));
        }
        CreateRulesRequest request = _seed == null ? new CreateRulesRequest()
                : mapper.convertValue(_seed, CreateRulesRequest.class);
        request.setGameModeId(_gameModeId);
        ApiResponse<RulesResponse> result = create(request);
        if (_seed != null) { mode.getManualFields().remove("rules"); mode.getManualFields().remove("formatStartDate"); }
        if (_seed != null && _seed.getFormatStartDate() != null && mode.getRules() != null) {
            mode.getRules().setFormatStartDateSourceId(null);
            mode.getRules().setFormatStartDateEvidenceJson(mapper.writeValueAsString(Map.of(
                    "basis", "SEED_CONFIGURATION", "formatStartDate", mode.getRules().getFormatStartDate().toString())));
            result.setData(response(mode));
        }
        return result;
    }

    private GameMode loadMode(Long _id) {
        if (_id == null) throw new BadRequestException("gameModeId is required");
        return changeService.activateDueForGame(_id);
    }

    private IngestedRules ingest(GameMode _mode) {
        String state = _mode.getScope() == GameScope.MULTI_STATE ? "MULTI" : _mode.getJurisdiction().getCode();
        return ingestionService.ingestRules(_mode.getId(), state);
    }

    private String confirmationToken(GameMode _mode, RulesDefinition _definition) {
        String payload = _mode.getId() + ":" + _mode.getFormatVersion() + ":"
                + changeService.encode(_definition.snapshot());
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(payload.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 unavailable", exception);
        }
    }

    private RulesResponse response(GameMode _mode) {
        if (_mode.getRules() == null) return null;
        Rules rules = _mode.getRules();
        RulesDefinition definition = RulesDefinition.from(rules).validated();
        return RulesResponse.builder()
                .id(rules.getId()).gameModeId(_mode.getId()).formatStartDate(definition.formatStartDate())
                .formatStartDateSourceId(rules.getFormatStartDateSourceId())
                .formatStartDateEvidence(rules.getFormatStartDateEvidenceJson() == null ? null
                        : mapper.readValue(rules.getFormatStartDateEvidenceJson(),
                                new tools.jackson.core.type.TypeReference<Map<String, Object>>() {}))
                .whiteMin(definition.whiteMin()).whiteMax(definition.whiteMax())
                .whitePickCount(definition.whitePickCount()).whiteOrdered(definition.whiteOrdered())
                .whiteAllowRepeats(definition.whiteAllowRepeats())
                .redMin(definition.redMin()).redMax(definition.redMax()).redPickCount(definition.redPickCount())
                .redOrdered(definition.redOrdered()).redAllowRepeats(definition.redAllowRepeats())
                .supportedPlayTypes(definition.supportedPlayTypes()).winningConditions(definition.winningConditions())
                .winningConditionsAvailable(!definition.winningConditions().isEmpty())
                .origin(_mode.getManualFields().contains("rules") && _mode.getManualFields().contains("formatStartDate") ? "MANUAL"
                        : _mode.getManualFields().contains("rules") || _mode.getManualFields().contains("formatStartDate") ? "MIXED" : "OFFICIAL")
                .manualFields(_mode.getManualFields().stream().filter(field -> Set.of("rules", "formatStartDate").contains(field))
                        .collect(java.util.stream.Collectors.toSet()))
                .fieldConflicts(GameInformationProposals.responses(_mode).stream()
                        .filter(row -> Set.of("rules", "formatStartDate").contains(row.field())).toList())
                .formatVersion(_mode.getFormatVersion()).build();
    }

    private void dateEvidence(Rules rules, IngestedRules input, boolean manual) {
        if (input.getFormatStartDate() == null) return;
        Map<String, Object> evidence = new LinkedHashMap<>();
        evidence.put("basis", manual ? "MANUAL_ENTRY" : "CONFIGURED_RULE_SOURCE");
        evidence.put("formatStartDate", input.getFormatStartDate().toString());
        Long sourceId = manual ? null : input.getSourceId();
        if (!manual && input.getMeta() != null) {
            if (input.getMeta().get("fieldSources") instanceof Map<?, ?> fields && fields.get("formatStartDate") instanceof Number id)
                sourceId = id.longValue();
            if (input.getMeta().get("fieldEvidence") instanceof Map<?, ?> fields && fields.get("formatStartDate") instanceof Map<?, ?> details)
                details.forEach((key, value) -> evidence.put(key.toString(), value));
        }
        rules.setFormatStartDateSourceId(sourceId);
        rules.setFormatStartDateEvidenceJson(mapper.writeValueAsString(evidence));
    }

    private static boolean hasFields(IngestedRules _r) {
        return _r.getFormatStartDate() != null || _r.getWhiteMin() != null || _r.getWhiteMax() != null
                || _r.getWhitePickCount() != null || _r.getWhiteOrdered() != null || _r.getWhiteAllowRepeats() != null
                || _r.getRedMin() != null || _r.getRedMax() != null || _r.getRedPickCount() != null
                || _r.getRedOrdered() != null || _r.getRedAllowRepeats() != null
                || _r.getSupportedPlayTypes() != null || _r.getWinningConditions() != null;
    }
}
