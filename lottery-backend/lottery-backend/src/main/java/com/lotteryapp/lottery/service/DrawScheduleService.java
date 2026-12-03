package com.lotteryapp.lottery.service;

import com.lotteryapp.common.exception.BadRequestException;
import com.lotteryapp.lottery.domain.gamemode.*;
import com.lotteryapp.lottery.dto.gamemode.DrawTimeSlotDto;
import org.springframework.stereotype.Service;
import java.time.*;
import java.util.*;

@Service
public class DrawScheduleService {
    private final com.lotteryapp.lottery.repository.DrawResultRepository drawRepository;
    private final TierAnalysisInvalidationService tierInvalidation;

    public DrawScheduleService(com.lotteryapp.lottery.repository.DrawResultRepository _drawRepository,
                               TierAnalysisInvalidationService tierInvalidation) {
        drawRepository = _drawRepository;
        this.tierInvalidation = tierInvalidation;
    }
    public record ScheduledDraw(LocalDate drawDate, String drawSlot, String label,
                                LocalTime drawTimeLocal, String drawTimeZoneId, Instant drawAt) {}

    public List<DrawTimeSlotDto> slots(GameMode _mode) {
        if (_mode.getDrawTimeSlots().isEmpty()) {
            return List.of(new DrawTimeSlotDto(DrawTimeSlot.DEFAULT, "Draw", new HashSet<>(_mode.getDrawDays()),
                    _mode.getDrawTimeLocal(), _mode.getDrawTimeZoneId()));
        }
        return _mode.getDrawTimeSlots().stream().map(slot -> new DrawTimeSlotDto(
                slot.getSlotKey(), slot.getLabel(), slot.getDrawDays(),
                slot.getDrawTimeLocal(), slot.getDrawTimeZoneId())).toList();
    }

    public String resolveSlot(GameMode _mode, String _key) {
        List<DrawTimeSlotDto> slots = slots(_mode);
        if (_key == null || _key.isBlank()) {
            if (slots.size() != 1) {
                throw new BadRequestException("Select a draw time slot", "DRAW_SLOT_REQUIRED",
                        Map.of("drawSlots", slots.stream().map(DrawTimeSlotDto::slotKey).toList()));
            }
            return slots.get(0).slotKey();
        }
        String key = _key.trim().toUpperCase(Locale.ROOT);
        if (slots.stream().noneMatch(slot -> slot.slotKey().equals(key))) {
            throw new BadRequestException("Unknown draw time slot: " + key);
        }
        return key;
    }

    public LocalTime timeFor(GameMode _mode, String _key) {
        return slots(_mode).stream().filter(slot -> slot.slotKey().equals(_key))
                .map(DrawTimeSlotDto::drawTimeLocal).filter(Objects::nonNull).findFirst().orElse(null);
    }

    public ScheduledDraw next(GameMode _mode) {
        return next(_mode, null);
    }

    public ScheduledDraw next(GameMode _mode, String _slot) {
        String selected = _slot == null || _slot.isBlank() ? null : resolveSlot(_mode, _slot);
        Instant now = Instant.now();
        return candidates(_mode, LocalDate.now(RuleChangeService.zoneFor(_mode)).minusDays(1), 16).stream()
                .filter(draw -> selected == null || selected.equals(draw.drawSlot()))
                .filter(draw -> sortInstant(draw).isAfter(now))
                .min(Comparator.comparing(this::sortInstant)).orElse(null);
    }

    public ScheduledDraw latestExpected(GameMode _mode) {
        Instant now = Instant.now();
        return candidates(_mode, LocalDate.now(RuleChangeService.zoneFor(_mode)).minusDays(15), 17).stream()
                .filter(draw -> !sortInstant(draw).isAfter(now))
                .max(Comparator.comparing(this::sortInstant)).orElse(null);
    }

    public boolean hasOccurred(ScheduledDraw _draw) {
        return !sortInstant(_draw).isAfter(Instant.now());
    }

    public List<ScheduledDraw> between(GameMode _mode, LocalDate _start, LocalDate _end) {
        long days = java.time.temporal.ChronoUnit.DAYS.between(_start, _end) + 1;
        if (days <= 0) return List.of();
        if (days > Integer.MAX_VALUE) throw new BadRequestException("Draw date range is too large");
        return candidates(_mode, _start, (int) days).stream()
                .sorted(Comparator.comparing(this::sortInstant)).toList();
    }

    public void configure(GameMode _mode, List<DrawTimeSlotDto> _slots, LocalTime _time, String _zone) {
        LocalTime time = _time == null ? _mode.getDrawTimeLocal() : _time;
        String zone = _zone == null ? _mode.getDrawTimeZoneId() : _zone;
        if ((time == null) != (zone == null || zone.isBlank())) {
            throw new BadRequestException("Draw time and timezone must be supplied together");
        }
        if (zone != null) validateZone(zone);
        _mode.setDrawTimeLocal(time);
        _mode.setDrawTimeZoneId(zone);
        if (_slots == null) {
            if (_mode.getDrawTimeSlots().size() == 1 && DrawTimeSlot.DEFAULT.equals(_mode.getDrawTimeSlots().get(0).getSlotKey())) {
                DrawTimeSlot slot = _mode.getDrawTimeSlots().get(0);
                slot.setDrawDays(new HashSet<>(_mode.getDrawDays()));
                slot.setDrawTimeLocal(time); slot.setDrawTimeZoneId(zone);
            }
            return;
        }
        if (_slots.isEmpty()) throw new BadRequestException("Supply at least one draw time slot");
        Set<String> keys = new HashSet<>();
        for (DrawTimeSlotDto input : _slots) {
            if (input == null || input.slotKey() == null || !input.slotKey().matches("[A-Za-z0-9_]{1,40}")
                    || input.label() == null || input.label().isBlank() || input.label().length() > 80
                    || input.drawDays() == null || input.drawDays().isEmpty() || input.drawDays().contains(null)
                    || input.drawTimeLocal() == null || input.drawTimeZoneId() == null) {
                throw new BadRequestException("Each draw time slot requires a key, label, days, time, and timezone");
            }
            String key = input.slotKey().toUpperCase(Locale.ROOT);
            if (DrawTimeSlot.UNASSIGNED.equals(key) || !keys.add(key)) {
                throw new BadRequestException("Duplicate or reserved draw time slot");
            }
            validateZone(input.drawTimeZoneId());
        }
        for (DrawTimeSlot existing : _mode.getDrawTimeSlots()) {
            if (!keys.contains(existing.getSlotKey())) {
                throw new BadRequestException("Keep existing time-slot keys to preserve result identity");
            }
        }
        for (DrawTimeSlotDto input : _slots) {
            String key = input.slotKey().toUpperCase(Locale.ROOT);
            DrawTimeSlot slot = _mode.getDrawTimeSlots().stream()
                    .filter(existing -> existing.getSlotKey().equals(key)).findFirst().orElse(null);
            if (slot == null) {
                slot = new DrawTimeSlot();
                slot.setGameMode(_mode);
                slot.setSlotKey(key);
                _mode.getDrawTimeSlots().add(slot);
            }
            slot.setLabel(input.label().trim());
            slot.setDrawDays(input.drawDays());
            slot.setDrawTimeLocal(input.drawTimeLocal());
            slot.setDrawTimeZoneId(input.drawTimeZoneId());
        }
    }

    public void remapLegacyDraws(GameMode _mode) {
        if (_mode.getDrawTimeSlots().isEmpty()) return;
        if (_mode.getDrawTimeSlots().stream().anyMatch(slot -> DrawTimeSlot.DEFAULT.equals(slot.getSlotKey()))) return;
        List<TierAnalysisInvalidationService.SlotChange> changes = new ArrayList<>();
        for (var draw : drawRepository.findAllByGameModeIdAndDrawSlot(_mode.getId(), DrawTimeSlot.DEFAULT)) {
            String previousSlot = draw.getDrawSlot();
            List<DrawTimeSlotDto> candidates = slots(_mode);
            if (candidates.size() == 1) {
                draw.setDrawSlot(candidates.get(0).slotKey());
                draw.setDrawTimeLocal(candidates.get(0).drawTimeLocal());
            } else {
                draw.setDrawSlot(DrawTimeSlot.UNASSIGNED);
            }
            if (draw.getFormatVersion() == _mode.getFormatVersion())
                changes.add(new TierAnalysisInvalidationService.SlotChange(draw.getDrawDate(), previousSlot, draw.getDrawSlot()));
        }
        tierInvalidation.slotsChanged(_mode, changes);
    }

    private List<ScheduledDraw> candidates(GameMode _mode, LocalDate _start, int _days) {
        List<ScheduledDraw> draws = new ArrayList<>();
        for (DrawTimeSlotDto slot : slots(_mode)) {
            ZoneId zone = slot.drawTimeZoneId() == null ? RuleChangeService.zoneFor(_mode)
                    : ZoneId.of(slot.drawTimeZoneId());
            for (int offset = 0; offset < _days; offset++) {
                LocalDate date = _start.plusDays(offset);
                if (!slot.drawDays().contains(DrawDay.valueOf(date.getDayOfWeek().name()))) continue;
                Instant moment = slot.drawTimeLocal() == null ? null
                        : date.atTime(slot.drawTimeLocal()).atZone(zone).toInstant();
                draws.add(new ScheduledDraw(date, slot.slotKey(), slot.label(),
                        slot.drawTimeLocal(), zone.getId(), moment));
            }
        }
        return draws;
    }

    private Instant sortInstant(ScheduledDraw _draw) {
        return _draw.drawAt() == null
                ? _draw.drawDate().plusDays(1).atStartOfDay(ZoneId.of(_draw.drawTimeZoneId())).toInstant()
                : _draw.drawAt();
    }

    private static void validateZone(String _zone) {
        try {
            ZoneId.of(_zone);
        } catch (DateTimeException exception) {
            throw new BadRequestException("Invalid draw timezone: " + _zone);
        }
    }
}
