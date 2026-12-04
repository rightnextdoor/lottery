package com.lotteryapp.lottery.service;

import com.lotteryapp.common.exception.BadRequestException;
import com.lotteryapp.lottery.domain.batch.*;
import com.lotteryapp.lottery.domain.gamemode.*;
import com.lotteryapp.lottery.dto.gamemode.DrawTimeSlotDto;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;
import java.time.*;
import java.util.*;

@Service @RequiredArgsConstructor
public class BatchAssignmentService {
    private final DrawScheduleService schedules;
    private final JsonMapper mapper = JsonMapper.builder().build();

    public void initialize(SavedBatch batch) {
        if (batch.getLastActivityAt() == null) batch.setLastActivityAt(batch.getCreatedAt());
        if (batch.isAssignmentInitialized()) return;
        batch.setAssignmentInitialized(true);
        try {
            var game = batch.getGameMode();
            if (batch.getCreatedAt() == null || game.getRules() == null || batch.getOriginalRulesJson() == null)
                throw new BadRequestException("Original creation time or ticket format is unavailable");
            if (game.getRules().getFormatStartDate() == null
                    || batch.getCreatedAt().atZone(RuleChangeService.zoneFor(game)).toLocalDate().isBefore(game.getRules().getFormatStartDate()))
                throw new BadRequestException("The original schedule/format cannot be recovered reliably");
            var original = mapper.readValue(batch.getOriginalRulesJson(), RulesDefinition.class);
            var current = com.lotteryapp.lottery.domain.batch.generator.TicketGenerationRules.definition(game.getRules()).validated();
            var old = new RulesDefinition(original.formatStartDate(), original.whiteMin(), original.whiteMax(), original.whitePickCount(),
                    original.whiteOrdered(), original.whiteAllowRepeats(), original.redMin(), original.redMax(), original.redPickCount(),
                    original.redOrdered(), original.redAllowRepeats(), original.supportedPlayTypes(), List.of()).validated();
            if (!old.snapshot().equals(current.snapshot())) throw new BadRequestException("Original batch format differs from current rules");
            String slot = schedules.resolveSlot(game, batch.getDrawSlot());
            var config = config(game, slot);
            if (config.drawTimeLocal() == null || config.drawTimeZoneId() == null)
                throw new BadRequestException("Original draw time or timezone is unavailable");
            assign(batch, firstAfter(game, slot, batch.getCreatedAt()));
            // Legacy aggregate checks did not establish an assigned-draw ticket evaluation.
            batch.setChecked(false);
        } catch (RuntimeException error) {
            batch.setCheckStatus(BatchStatus.ASSIGNMENT_UNAVAILABLE);
            batch.setAssignmentError("Assignment unavailable: " + error.getMessage());
        }
    }

    public void assignNew(SavedBatch batch, LocalDate requestedDate) {
        var game = batch.getGameMode();
        String slot = schedules.resolveSlot(game, batch.getDrawSlot());
        var target = requestedDate == null ? firstAfter(game, slot, Instant.now()) : on(game, slot, requestedDate);
        if (!moment(target).isAfter(Instant.now())) throw new BadRequestException("Assigned drawing must be in the future");
        assign(batch, target);
        batch.setAssignmentInitialized(true);
    }

    public boolean reschedule(SavedBatch batch, LocalDate date, String slot) {
        initialize(batch);
        if (batch.hasAssignedAttempt())
            throw new BadRequestException("This batch's scheduled drawing has already been checked and cannot be changed");
        if (batch.getAssignedDrawDate() == null)
            throw new BadRequestException("Original assignment is unavailable; create a new batch rather than guessing its intended drawing");
        Instant now = Instant.now();
        if (!dueAt(batch).isAfter(now))
            throw new BadRequestException("This batch's scheduled drawing has already occurred and cannot be changed");
        String selected = schedules.resolveSlot(batch.getGameMode(), slot == null ? batch.getDrawSlot() : slot);
        if (date.equals(batch.getAssignedDrawDate()) && selected.equals(batch.getDrawSlot())) return false;

        var configured = config(batch.getGameMode(), selected);
        ZoneId zone = configured.drawTimeZoneId() == null ? RuleChangeService.zoneFor(batch.getGameMode()) : ZoneId.of(configured.drawTimeZoneId());
        if (date.isBefore(LocalDate.now(zone)))
            throw new BadRequestException("Cannot schedule this batch for a drawing that has already occurred");
        var target = on(batch.getGameMode(), selected, date);
        if (!moment(target).isAfter(now))
            throw new BadRequestException("Cannot schedule this batch for a drawing that has already occurred");
        assign(batch, target);
        return true;
    }

    public DrawScheduleService.ScheduledDraw on(GameMode game, String slot, LocalDate date) {
        var config = config(game, schedules.resolveSlot(game, slot));
        Set<DrawDay> days = config.drawDays();
        for (var period : game.getDrawScheduleHistory())
            if (period.getSlotKey().equals(config.slotKey()) && !date.isBefore(period.getStartDate()) && !date.isAfter(period.getEndDate())) {
                days = period.days(); break;
            }
        if (!days.contains(DrawDay.valueOf(date.getDayOfWeek().name())))
            throw new BadRequestException("This game has no scheduled drawing for the selected date and time slot");
        String zone = config.drawTimeZoneId() == null ? RuleChangeService.zoneFor(game).getId() : config.drawTimeZoneId();
        return new DrawScheduleService.ScheduledDraw(date, config.slotKey(), config.label(), config.drawTimeLocal(), zone,
                config.drawTimeLocal() == null ? null : date.atTime(config.drawTimeLocal()).atZone(ZoneId.of(zone)).toInstant());
    }

    private DrawScheduleService.ScheduledDraw firstAfter(GameMode game, String slot, Instant after) {
        var config = config(game, slot);
        String zone = config.drawTimeZoneId() == null ? RuleChangeService.zoneFor(game).getId() : config.drawTimeZoneId();
        LocalDate start = after.atZone(ZoneId.of(zone)).toLocalDate();
        for (int i = 0; i < 16; i++) {
            DrawScheduleService.ScheduledDraw target;
            try { target = on(game, slot, start.plusDays(i)); }
            catch (BadRequestException absent) { continue; }
            if (moment(target).isAfter(after)) return target;
        }
        throw new BadRequestException("No upcoming drawing can be identified from the configured schedule");
    }

    private DrawTimeSlotDto config(GameMode game, String slot) {
        return schedules.slots(game).stream().filter(s -> s.slotKey().equals(slot)).findFirst()
                .orElseThrow(() -> new BadRequestException("Original draw time slot is unavailable"));
    }

    private void assign(SavedBatch batch, DrawScheduleService.ScheduledDraw target) {
        batch.setAssignedDrawDate(target.drawDate()); batch.setAssignedDrawAt(target.drawAt());
        batch.setAssignedDrawTimeZoneId(target.drawTimeZoneId()); batch.setDrawSlot(target.drawSlot());
        batch.setAssignedFormatVersion(batch.getGameMode().getFormatVersion());
        batch.setAssignmentError(null); batch.setCheckStatus(BatchStatus.WAITING_FOR_DRAW);
    }

    public Instant dueAt(SavedBatch batch) {
        return batch.getAssignedDrawAt() != null ? batch.getAssignedDrawAt()
                : batch.getAssignedDrawDate().plusDays(1).atStartOfDay(ZoneId.of(batch.getAssignedDrawTimeZoneId() == null
                    ? RuleChangeService.zoneFor(batch.getGameMode()).getId() : batch.getAssignedDrawTimeZoneId())).toInstant();
    }
    public boolean hasOccurred(DrawScheduleService.ScheduledDraw draw) { return !moment(draw).isAfter(Instant.now()); }
    private Instant moment(DrawScheduleService.ScheduledDraw draw) {
        return draw.drawAt() == null ? draw.drawDate().plusDays(1).atStartOfDay(ZoneId.of(draw.drawTimeZoneId())).toInstant() : draw.drawAt();
    }
}
