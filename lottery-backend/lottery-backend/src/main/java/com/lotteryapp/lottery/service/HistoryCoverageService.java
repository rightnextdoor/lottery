package com.lotteryapp.lottery.service;

import com.lotteryapp.common.exception.BadRequestException;
import com.lotteryapp.lottery.domain.gamemode.*;
import com.lotteryapp.lottery.domain.draw.DrawIdentity;
import com.lotteryapp.lottery.dto.gamemode.DrawTimeSlotDto;
import com.lotteryapp.lottery.repository.DrawResultRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;

@Service @RequiredArgsConstructor
public class HistoryCoverageService {
    private final DrawScheduleService schedules;
    private final DrawResultRepository draws;
    private final JsonMapper mapper = JsonMapper.builder().build();
    public record Coverage(long expected, long available, List<DrawIdentity> missing) {
        public boolean ready() { return missing.isEmpty(); }
        public List<DrawIdentity> sample() { return missing.stream().limit(20).toList(); }
    }

    public LocalDate latestCompleted(GameMode mode) {
        var latest = schedules.latestExpected(mode);
        return latest == null ? LocalDate.now(RuleChangeService.zoneFor(mode)).minusDays(1) : latest.drawDate();
    }
    public List<DrawIdentity> expected(GameMode mode, LocalDate start, LocalDate end, String slot) {
        if (end.isBefore(start)) return List.of();
        if (ChronoUnit.DAYS.between(start, end) > 36_600) throw new BadRequestException("History range exceeds the 100-year import limit");
        List<DrawIdentity> result = new ArrayList<>();
        Instant now = Instant.now();
        List<DrawTimeSlotDto> slots = schedules.slots(mode);
        for (LocalDate date = start; !date.isAfter(end); date = date.plusDays(1)) {
            for (DrawTimeSlotDto configured : slots) {
                if (slot != null && !configured.slotKey().equals(slot)) continue;
                Set<DrawDay> days = configured.drawDays();
                for (DrawSchedulePeriod period : mode.getDrawScheduleHistory())
                    if (period.getSlotKey().equals(configured.slotKey()) && !date.isBefore(period.getStartDate())
                            && !date.isAfter(period.getEndDate())) { days = period.days(); break; }
                if (!days.contains(DrawDay.valueOf(date.getDayOfWeek().name()))) continue;
                ZoneId zone = configured.drawTimeZoneId() == null ? RuleChangeService.zoneFor(mode) : ZoneId.of(configured.drawTimeZoneId());
                boolean occurred = configured.drawTimeLocal() == null ? date.isBefore(LocalDate.now(zone))
                        : !date.atTime(configured.drawTimeLocal()).atZone(zone).toInstant().isAfter(now);
                if (occurred) result.add(new DrawIdentity(date, configured.slotKey()));
            }
        }
        return result;
    }
    public Coverage coverage(GameMode mode, LocalDate start, LocalDate end, String slot) {
        List<DrawIdentity> expected = expected(mode, start, end, slot);
        Set<DrawIdentity> stored = new HashSet<>();
        if (!end.isBefore(start)) for (var draw : draws.findIdentities(mode.getId(), mode.getFormatVersion(), start, end))
            if (slot == null || slot.equals(draw.getDrawSlot())) stored.add(new DrawIdentity(draw.getDrawDate(), draw.getDrawSlot()));
        return new Coverage(expected.size(), stored.size(), expected.stream().filter(key -> !stored.contains(key)).toList());
    }
    public String fingerprint(GameMode mode) {
        Map<String, Object> snapshot = new TreeMap<>();
        for (var slot : schedules.slots(mode)) snapshot.put(slot.slotKey(),
                List.of(new TreeSet<>(slot.drawDays()), Objects.toString(slot.drawTimeLocal(), ""),
                        Objects.toString(slot.drawTimeZoneId(), "")));
        mode.getDrawScheduleHistory().stream().sorted(Comparator.comparing(DrawSchedulePeriod::getSlotKey)
                .thenComparing(DrawSchedulePeriod::getStartDate)).forEach(period ->
                snapshot.put(period.getSlotKey() + ":" + period.getStartDate() + ":" + period.getEndDate(), period.getDayMask()));
        try { return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                .digest(mapper.writeValueAsBytes(snapshot))); }
        catch (java.security.NoSuchAlgorithmException error) { throw new IllegalStateException(error); }
    }
    public void prepareKnownCalendar(GameMode mode) {
        LocalDate mondayAdded = LocalDate.of(2021, 8, 23);
        if (!mode.getDrawScheduleHistory().isEmpty() || mode.getRules() == null || mode.getRules().getFormatStartDate() == null
                || !mode.getRules().getFormatStartDate().isBefore(mondayAdded)) return;
        boolean powerball = "MULTI.POWERBALL".equals(mode.getOfficialIdentity());
        boolean lotto = "TX.LOTTO_TEXAS".equals(mode.getOfficialIdentity());
        if ((!powerball && !lotto) || mode.getOwnership() != GameOwnership.OFFICIAL
                || schedules.slots(mode).size() != 1 || !DrawTimeSlot.DEFAULT.equals(schedules.slots(mode).get(0).slotKey())
                || !schedules.slots(mode).get(0).drawDays().equals(EnumSet.of(DrawDay.MONDAY, DrawDay.WEDNESDAY, DrawDay.SATURDAY))) return;
        DrawSchedulePeriod period = new DrawSchedulePeriod();
        period.setSlotKey(DrawTimeSlot.DEFAULT); period.setStartDate(mode.getRules().getFormatStartDate());
        period.setEndDate(mondayAdded.minusDays(1)); period.days(EnumSet.of(DrawDay.WEDNESDAY, DrawDay.SATURDAY));
        period.setSourceRef(powerball
                ? "https://www.powerball.com/powerballr-launch-new-monday-drawing-double-playr-add-feature"
                : "https://www.texaslottery.com/export/sites/lottery/About_Us/Milestones/index.html");
        mode.getDrawScheduleHistory().add(period);
    }
}
