package com.lotteryapp.lottery.service;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;
import com.lotteryapp.common.exception.*;
import com.lotteryapp.lottery.domain.gamemode.*;
import com.lotteryapp.lottery.dto.rules.response.RuleChangeResponse;
import com.lotteryapp.lottery.repository.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.*;
import java.util.*;

@Service
@RequiredArgsConstructor
public class RuleChangeService {
    private final GameModeRepository gameModeRepository;
    private final RuleChangeRepository changeRepository;
    private final DrawResultRepository drawRepository;
    private final DrawConflictRepository conflictRepository;
    private final SavedBatchRepository batchRepository;
    private final GameLifecycleNoticeRepository lifecycleNotices;
    private final NumberBallService numberBallService;
    private final EntityManager entityManager;
    private final TierAnalysisCleanupService tierAnalyses;
    private final LegacyGenerationMigrationService generationMigration;
    private final JsonMapper mapper = JsonMapper.builder().build();

    @Transactional
    public GameMode activateDueForGame(Long _gameModeId) {
        GameMode mode = gameModeRepository.findLockedById(_gameModeId)
                .orElseThrow(() -> new NotFoundException("GameMode not found"));
        entityManager.refresh(mode, LockModeType.PESSIMISTIC_WRITE);
        if (!mode.isConflictPolicyInitialized()) {
            GameInformationProposals.expandLegacySchedule(mode);
            if (mode.getRules() != null && mode.getRules().getFormatStartDateEvidenceJson() != null) {
                var evidence = mapper.readTree(mode.getRules().getFormatStartDateEvidenceJson());
                if (evidence.has("basis") && "MANUAL_ENTRY".equals(evidence.get("basis").asText())) mode.getManualFields().add("formatStartDate");
            }
            var history = changeRepository.findByGameModeIdOrderByCreatedAtDesc(mode.getId());
            history.stream().filter(change -> change.getKind() == RuleChange.Kind.FORMAT && change.getStatus() == RuleChange.Status.APPLIED)
                    .findFirst().filter(change -> !change.isOfficial()).ifPresent(change -> {
                        var difference = mapper.readTree(change.getDifferencesJson());
                        if (difference.propertyNames().stream().anyMatch(field -> !field.equals("formatStartDate"))) mode.getManualFields().add("rules");
                    });
            mode.setConflictPolicyInitialized(true);
        }
        activateDue(mode);
        return mode;
    }

    private void activateDue(GameMode _mode) {
        generationMigration.initialize(_mode);
        if (_mode.getLifecycle() == GameLifecycle.DISCONTINUED) return;
        LocalDate today = LocalDate.now(zoneFor(_mode));
        for (RuleChange change : changeRepository.findByGameModeIdAndStatusOrderByEffectiveDateAsc(
                _mode.getId(), RuleChange.Status.PENDING)) {
            if (change.getEffectiveDate().isAfter(today)) continue;
            if (change.getBaseFormatVersion() != _mode.getFormatVersion()) {
                change.setStatus(RuleChange.Status.SUPERSEDED);
                continue;
            }
            RulesDefinition next = decode(change.getDefinitionJson(), RulesDefinition.class).validated();
            boolean replacing = _mode.getRules() != null;
            if (replacing) {
                tierAnalyses.deleteForGame(_mode.getId());
                conflictRepository.deleteAll(conflictRepository.findAllByGameModeId(_mode.getId()));
                conflictRepository.flush();
                drawRepository.deleteAll(drawRepository.findByGameModeIdOrderByDrawDateDesc(
                        _mode.getId(), org.springframework.data.domain.Pageable.unpaged()));
                drawRepository.flush();
                var invalidBatches = batchRepository.findAllByGameModeId(_mode.getId());
                invalidBatches.forEach(batch -> batch.setInvalidRulesChanged(true));
                if (!invalidBatches.isEmpty()) {
                    GameLifecycleNotice notice = new GameLifecycleNotice();
                    notice.setId("RULES_CHANGED:" + _mode.getId() + ":" + change.getId());
                    notice.setGameModeId(_mode.getId()); notice.setGameName(_mode.getDisplayName());
                    notice.setKind("RULES_CHANGED");
                    notice.setBatchIdsJson(encode(invalidBatches.stream().map(batch -> batch.getId()).toList()));
                    lifecycleNotices.save(notice);
                }
            } else {
                _mode.setRules(new Rules());
            }
            next.applyTo(_mode.getRules());
            if (change.isOfficial()) {
                Set<String> officialFields = change.getOfficialFieldsJson() == null ? Set.of("rules", "formatStartDate")
                        : mapper.readValue(change.getOfficialFieldsJson(), new TypeReference<Set<String>>() {});
                for (String field : officialFields) { _mode.getManualFields().remove(field); GameInformationProposals.clear(_mode, field); }
                if (change.isManualStartDateOverride()) _mode.getManualFields().add("formatStartDate");
            } else {
                _mode.getManualFields().addAll(Set.of("rules", "formatStartDate"));
                GameInformationProposals.manualEdited(_mode, "rules", next);
                GameInformationProposals.manualEdited(_mode, "formatStartDate", next.formatStartDate());
            }
            _mode.getRules().setFormatStartDateSourceId(null);
            _mode.getRules().setFormatStartDateEvidenceJson(null);
            _mode.setFormatVersion(_mode.getFormatVersion() + 1);
            generationMigration.resetForFormat(_mode);
            _mode.setLatestDrawDate(null);
            _mode.setLatestDrawSlot(null);
            _mode.setLatestWhiteWinningCsv(null);
            _mode.setLatestRedWinningCsv(null);
            _mode.setLatestJackpotAmount(null);
            _mode.setLatestCashValue(null);
            _mode.setStatus(GameModeStatus.OUT_OF_DATE);
            gameModeRepository.saveAndFlush(_mode);
            numberBallService.initializeForGameMode(_mode);
            change.setStatus(RuleChange.Status.APPLIED);
            change.setAppliedAt(Instant.now());
        }
    }

    @Transactional
    public RuleChange schedule(GameMode _mode, RulesDefinition _next, boolean _official) {
        return schedule(_mode, _next, _official, null);
    }

    @Transactional
    public RuleChange schedule(GameMode _mode, RulesDefinition _next, boolean _official, Set<String> _officialFields) {
        if (_mode.getRules() != null) {
            var format = com.lotteryapp.lottery.domain.batch.generator.TicketGenerationRules.definition(_mode.getRules()).validated();
            var current = new RulesDefinition(format.formatStartDate(), format.whiteMin(), format.whiteMax(), format.whitePickCount(),
                    format.whiteOrdered(), format.whiteAllowRepeats(), format.redMin(), format.redMax(), format.redPickCount(),
                    format.redOrdered(), format.redAllowRepeats(), format.supportedPlayTypes(), _mode.getRules().getWinningConditions());
            var differences = _next.differences(current);
            if (differences.isEmpty() || differences.keySet().equals(Set.of("winningConditions"))) {
                RuleChange change = new RuleChange();
                change.setGameMode(_mode); change.setKind(RuleChange.Kind.GAME_INFO);
                change.setStatus(RuleChange.Status.APPLIED); change.setOfficial(_official);
                change.setEffectiveDate(LocalDate.now(zoneFor(_mode))); change.setBaseFormatVersion(_mode.getFormatVersion());
                change.setDefinitionJson(encode(_next)); change.setDifferencesJson(encode(differences)); change.setAppliedAt(Instant.now());
                _next.applyTo(_mode.getRules());
                if (!_official) {
                    _mode.getManualFields().add("rules");
                    GameInformationProposals.manualEdited(_mode, "rules", _next);
                }
                return changeRepository.save(change);
            }
        }
        for (RuleChange pending : changeRepository.findByGameModeIdAndStatusOrderByEffectiveDateAsc(
                _mode.getId(), RuleChange.Status.PENDING)) {
            if (pending.getBaseFormatVersion() == _mode.getFormatVersion()
                    && decode(pending.getDefinitionJson(), RulesDefinition.class).snapshot().equals(_next.snapshot())
                    && pending.isOfficial() == _official) {
                if (_official && pending.getOfficialFieldsJson() != null) {
                    if (_officialFields == null) pending.setOfficialFieldsJson(null);
                    else {
                        var fields = mapper.readValue(pending.getOfficialFieldsJson(), new TypeReference<Set<String>>() {});
                        fields.addAll(_officialFields); pending.setOfficialFieldsJson(encode(fields));
                    }
                }
                activateDue(_mode);
                return pending;
            }
            pending.setStatus(RuleChange.Status.SUPERSEDED);
        }
        RuleChange change = new RuleChange();
        change.setGameMode(_mode);
        change.setEffectiveDate(_next.formatStartDate());
        change.setOfficial(_official);
        change.setOfficialFieldsJson(_officialFields == null ? null : encode(_officialFields));
        change.setBaseFormatVersion(_mode.getFormatVersion());
        change.setDefinitionJson(encode(_next));
        change.setDifferencesJson(encode(_next.differences(_mode.getRules() == null
                ? null : RulesDefinition.from(_mode.getRules()).validated())));
        changeRepository.saveAndFlush(change);
        activateDue(_mode);
        return change;
    }

    @Transactional
    public List<RuleChangeResponse> changes(Long _gameModeId) {
        activateDueForGame(_gameModeId);
        return changeRepository.findByGameModeIdOrderByCreatedAtDesc(_gameModeId)
                .stream().map(this::response).toList();
    }

    @Transactional
    public void acknowledge(Long _gameModeId, Long _changeId) {
        RuleChange change = changeRepository.findById(_changeId)
                .orElseThrow(() -> new NotFoundException("Rule change not found"));
        if (!change.getGameMode().getId().equals(_gameModeId)) {
            throw new BadRequestException("Rule change belongs to another game");
        }
        change.setNotificationAcknowledged(true);
    }

    @Transactional
    public void deleteForGame(Long _gameModeId) {
        changeRepository.deleteAll(changeRepository.findByGameModeIdOrderByCreatedAtDesc(_gameModeId));
        changeRepository.flush();
    }

    @Transactional
    public void recordInformationChange(GameMode _mode, Map<String, Object> _differences) {
        if (_differences.isEmpty()) return;
        RuleChange change = new RuleChange();
        change.setGameMode(_mode);
        change.setKind(RuleChange.Kind.GAME_INFO);
        change.setStatus(RuleChange.Status.APPLIED);
        change.setOfficial(true);
        change.setEffectiveDate(LocalDate.now(zoneFor(_mode)));
        change.setBaseFormatVersion(_mode.getFormatVersion());
        change.setDefinitionJson("null");
        change.setDifferencesJson(encode(_differences));
        change.setAppliedAt(Instant.now());
        changeRepository.save(change);
    }

    public RuleChangeResponse response(RuleChange _change) {
        try {
            return new RuleChangeResponse(_change.getId(), _change.getGameMode().getId(),
                    _change.getEffectiveDate(), _change.isOfficial(), _change.getStatus(), _change.getKind(),
                    decode(_change.getDefinitionJson(), RulesDefinition.class),
                    mapper.readValue(_change.getDifferencesJson(), new TypeReference<Map<String, Object>>() {}),
                    _change.getAppliedAt(), _change.isNotificationAcknowledged());
        } catch (tools.jackson.core.JacksonException exception) {
            throw new IllegalStateException("Cannot read stored rule-change summary", exception);
        }
    }

    public String encode(Object _value) {
        try {
            return mapper.writeValueAsString(_value);
        } catch (tools.jackson.core.JacksonException exception) {
            throw new IllegalStateException("Cannot store rule change", exception);
        }
    }

    private <T> T decode(String _json, Class<T> _type) {
        try {
            return mapper.readValue(_json, _type);
        } catch (tools.jackson.core.JacksonException exception) {
            throw new IllegalStateException("Cannot read stored rule change", exception);
        }
    }

    public static ZoneId zoneFor(GameMode _mode) {
        String zone = _mode.getDrawTimeZoneId();
        if ((zone == null || zone.isBlank()) && !_mode.getDrawTimeSlots().isEmpty()) {
            zone = _mode.getDrawTimeSlots().get(0).getDrawTimeZoneId();
        }
        return zone == null || zone.isBlank() ? ZoneId.of("America/Chicago") : ZoneId.of(zone);
    }
}
