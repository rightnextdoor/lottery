package com.lotteryapp.lottery.service;

import com.lotteryapp.lottery.domain.draw.DrawResult;
import com.lotteryapp.lottery.domain.gamemode.*;
import com.lotteryapp.lottery.domain.numbers.tier.*;
import com.lotteryapp.lottery.repository.*;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import tools.jackson.databind.json.JsonMapper;
import java.time.*;
import java.util.*;

@Service @RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class TierAnalysisInvalidationService {
    private final TierAnalysisRepository analyses;
    private final TierAssignmentSettingsRepository settings;
    private final EntityManager entityManager;
    private final JsonMapper mapper = JsonMapper.builder().build();

    public void acceptedChanges(GameMode game, Collection<DrawResult> changed) {
        Map<String, NavigableSet<LocalDate>> dates = new HashMap<>();
        for (var draw : changed) {
            if (draw.isActiveValuesChanged() && draw.getFormatVersion() == game.getFormatVersion())
                dates.computeIfAbsent(draw.getDrawSlot(), ignored -> new TreeSet<>()).add(draw.getDrawDate());
        }
        if (!dates.isEmpty()) acceptedDates(game, dates);
    }

    public void slotChanged(GameMode game, LocalDate date, String oldSlot, String newSlot) {
        slotsChanged(game, List.of(new SlotChange(date, oldSlot, newSlot)));
    }

    public record SlotChange(LocalDate date, String oldSlot, String newSlot) {}

    public void slotsChanged(GameMode game, Collection<SlotChange> changes) {
        Map<String, NavigableSet<LocalDate>> dates = new HashMap<>();
        for (var change : changes) {
            dates.computeIfAbsent(change.oldSlot(), ignored -> new TreeSet<>()).add(change.date());
            dates.computeIfAbsent(change.newSlot(), ignored -> new TreeSet<>()).add(change.date());
        }
        if (!dates.isEmpty()) acceptedDates(game, dates);
    }

    private void acceptedDates(GameMode game, Map<String, NavigableSet<LocalDate>> dates) {
        game.setTierInputRevision(Math.incrementExact(game.getTierInputRevision()));
        var configured = settings.findById(game.getId()).orElse(null);
        long revision = configured == null ? 0 : configured.getRevision();
        for (var analysis : analyses.findByGameModeIdAndFormatVersionOrderById(game.getId(), game.getFormatVersion())) {
            if (analysis.getSettingsRevision() != revision || analysis.getStatus() == TierAnalysis.Status.STALE) continue;
            analysis.setInputRevision(game.getTierInputRevision());
            var slotDates = dates.get(analysis.getDrawSlot());
            if (slotDates == null) continue;
            LocalDate first = slotDates.ceiling(analysis.getStartDate());
            if (first == null) continue;
            LocalDate last = slotDates.last();
            if (last.isAfter(analysis.getEndDate())) analysis.setEndDate(last);
            queueFrom(analysis, first, "Accepted draw history changed");
        }
    }

    public void settingsChanged(GameMode game, TierAssignmentSettings configured) {
        var existing = analyses.findByGameModeIdAndFormatVersionOrderById(game.getId(), game.getFormatVersion());
        Map<String, TierAnalysis> latest = new HashMap<>();
        for (var analysis : existing) {
            String scope = analysis.getDrawSlot() + "|" + analysis.getStartDate() + "|" + analysis.getCalculationVersion();
            latest.merge(scope, analysis, (left, right) ->
                    left.getSettingsRevision() >= right.getSettingsRevision() ? left : right);
        }
        Set<String> ids = new HashSet<>();
        existing.forEach(a -> ids.add(a.getId()));
        for (var previous : latest.values()) {
            if (!activeSlots(game).contains(previous.getDrawSlot())) continue;
            if (previous.getSettingsRevision() == configured.getRevision()) continue;
            String id = TierAnalysisIdentity.key(game.getId(), game.getFormatVersion(), previous.getDrawSlot(),
                    previous.getStartDate(), configured.getRevision(), previous.getCalculationVersion());
            if (ids.contains(id)) continue;
            var replacement = replacement(previous, configured, game.getTierInputRevision());
            replacement.setId(id);
            entityManager.persist(replacement);
            ids.add(id);
        }
        for (var analysis : existing) {
            if (analysis.getSettingsRevision() == configured.getRevision()
                    || analysis.getStatus() == TierAnalysis.Status.STALE) continue;
            analysis.setGeneration(analysis.getGeneration() + 1);
            analysis.setStatus(TierAnalysis.Status.STALE);
            analysis.setLeaseToken(null); analysis.setLeaseUntil(null); analysis.setNextAttemptAt(null);
            analysis.setMessage("Replaced by the current tier assignment settings");
        }
    }

    private TierAnalysis replacement(TierAnalysis previous, TierAssignmentSettings configured, long inputRevision) {
        var a = new TierAnalysis();
        a.setGameModeId(previous.getGameModeId()); a.setFormatVersion(previous.getFormatVersion());
        a.setSettingsRevision(configured.getRevision()); a.setCalculationVersion(previous.getCalculationVersion());
        a.setInputRevision(inputRevision); a.setCalendarFingerprint(previous.getCalendarFingerprint());
        a.setDrawSlot(previous.getDrawSlot()); a.setStartDate(previous.getStartDate()); a.setEndDate(previous.getEndDate());
        a.setHotPercent(configured.getHotPercent()); a.setMidPercent(configured.getMidPercent());
        a.setWhiteMin(previous.getWhiteMin()); a.setWhiteMax(previous.getWhiteMax());
        a.setWhitePickCount(previous.getWhitePickCount()); a.setWhiteAllowRepeats(previous.isWhiteAllowRepeats());
        a.setRedMin(previous.getRedMin()); a.setRedMax(previous.getRedMax());
        a.setRedPickCount(previous.getRedPickCount()); a.setRedAllowRepeats(previous.isRedAllowRepeats());
        a.setStateJson(mapper.writeValueAsString(TierReplayState.initial(a)));
        queueFrom(a, a.getStartDate(), "Tier assignment settings changed");
        return a;
    }

    public void calendarChanged(GameMode game, String fingerprint) {
        var configured = settings.findById(game.getId()).orElse(null);
        long revision = configured == null ? 0 : configured.getRevision();
        for (var a : analyses.findByGameModeIdAndFormatVersionOrderById(game.getId(), game.getFormatVersion())) {
            if (a.getSettingsRevision() != revision || a.getStatus() == TierAnalysis.Status.STALE) continue;
            if (!activeSlots(game).contains(a.getDrawSlot())) {
                a.setGeneration(a.getGeneration() + 1);
                a.setStatus(TierAnalysis.Status.STALE);
                a.setLeaseToken(null); a.setLeaseUntil(null); a.setNextAttemptAt(null);
                a.setMessage("This draw slot is no longer configured");
                continue;
            }
            if (fingerprint.equals(a.getCalendarFingerprint())) continue;
            a.setCalendarFingerprint(fingerprint);
            queueFrom(a, a.getStartDate(), "Draw schedule changed");
        }
    }

    private Set<String> activeSlots(GameMode game) {
        if (game.getDrawTimeSlots().isEmpty()) return Set.of(DrawTimeSlot.DEFAULT);
        Set<String> slots = new HashSet<>();
        game.getDrawTimeSlots().forEach(slot -> slots.add(slot.getSlotKey()));
        return slots;
    }

    public void queueFrom(TierAnalysis analysis, LocalDate boundary, String message) {
        LocalDate first = boundary.isBefore(analysis.getStartDate()) ? analysis.getStartDate() : boundary;
        if (analysis.getDirtyFrom() == null || first.isBefore(analysis.getDirtyFrom())) analysis.setDirtyFrom(first);
        analysis.setGeneration(analysis.getGeneration() + 1);
        analysis.setStatus(TierAnalysis.Status.QUEUED);
        analysis.setLeaseToken(null); analysis.setLeaseUntil(null);
        analysis.setNextAttemptAt(Instant.now()); analysis.setMessage(message);
    }
}
