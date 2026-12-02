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
            GameInformationCheckState.rulesSucceeded(mode);
            return ApiResponse.ok("Rules already up to date", response(mode), null, Map.of("rulesChanged", false));
        }
        if (current.formatStartDate() == null && next.formatStartDate() != null
                && !next.formatStartDate().isAfter(LocalDate.now(RuleChangeService.zoneFor(mode)))
                && differences.size() == 1 && differences.containsKey("formatStartDate")) {
            mode.getRules().setFormatStartDate(next.formatStartDate());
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
        if (input.getFormatStartDate() == null) {
            meta.put("effectiveDateRequired", true);
            return ApiResponse.ok("A changed format requires its effective date", response(mode), null, meta);
        }
        if (!manual && !Boolean.TRUE.equals(input.getConfirmedFormatChange())) {
            meta.put("conflict", true);
            meta.put("officialChangeUnconfirmed", true);
            return ApiResponse.ok("Official rules differ and require review", response(mode), null, meta);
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

    public ApiResponse<RulesResponse> detail(GetRulesDetailRequest _request) {
        if (_request == null) throw new BadRequestException("Request body is required");
        GameMode mode = loadMode(_request.getGameModeId());
        if (mode.getRules() == null) throw new NotFoundException("No active rules for this game");
        return ApiResponse.ok("Rules loaded", response(mode));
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
