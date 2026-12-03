package com.lotteryapp.lottery.service;

import com.lotteryapp.lottery.domain.batch.generator.GameGenerationChoices;
import com.lotteryapp.lottery.domain.gamemode.GameMode;
import com.lotteryapp.lottery.repository.GameGenerationChoicesRepository;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;
import java.util.*;

@Service @RequiredArgsConstructor
public class LegacyGenerationMigrationService {
    private final JdbcTemplate jdbc;
    private final EntityManager entities;
    private final GameGenerationChoicesRepository choices;
    private final JsonMapper mapper = JsonMapper.builder().build();

    @Transactional(propagation = Propagation.MANDATORY)
    public GameGenerationChoices initialize(GameMode game) {
        var existing = choices.findById(game.getId()).orElse(null);
        if (existing != null) {
            if (existing.getFormatVersion() != game.getFormatVersion()) {
                existing.setChoicesJson(null);
                existing.setFormatVersion(game.getFormatVersion());
                existing.setRevision(existing.getRevision() + 1);
            }
            return existing;
        }
        var profile = new GameGenerationChoices();
        profile.setGameModeId(game.getId());
        profile.setFormatVersion(game.getFormatVersion());
        List<String> warnings = new ArrayList<>();
        var presets = table("generator_spec")
                ? jdbc.queryForList("select * from generator_spec where game_mode_id = ? order by id", game.getId())
                : List.<Map<String, Object>>of();
        Map<String, Object> archive = new LinkedHashMap<>();
        archive.put("presets", presets.stream().map(this::jsonSafe).toList());
        if (column("game_mode", "tier_range_start_date")) {
            var range = jdbc.queryForList("select tier_range_start_date, tier_range_end_date from game_mode where id = ?", game.getId());
            archive.put("sharedRange", range.stream().map(this::jsonSafe).toList());
        }
        List<Map<String, Object>> allocations = new ArrayList<>();
        for (var preset : presets) {
            if (table("generator_spec_play_type_count")) allocations.addAll(jdbc.queryForList(
                    "select * from generator_spec_play_type_count where generator_spec_id = ?", preset.get("id")));
        }
        archive.put("playTypeAllocations", allocations.stream().map(this::jsonSafe).toList());
        if (presets.size() == 1 && game.getRules() != null) {
            var preset = presets.get(0);
            Long main = convertGroup(id(preset.get("white_group_id")), game.getId(), "WHITE", game.getRules().getWhitePickCount());
            int bonusCount = game.getRules().getRedPickCount() == null ? 0 : game.getRules().getRedPickCount();
            Long bonus = convertGroup(id(preset.get("red_group_id")), game.getId(), "RED", bonusCount);
            boolean convertible = (preset.get("white_group_id") == null || main != null)
                    && (preset.get("red_group_id") == null || bonus != null)
                    && !(preset.get("white_group_id") != null && preset.get("main_combination_id") != null)
                    && !(preset.get("red_group_id") != null && preset.get("bonus_combination_id") != null);
            if (main == null) main = id(preset.get("main_combination_id"));
            if (bonus == null) bonus = id(preset.get("bonus_combination_id"));
            if (convertible && game.getDrawTimeSlots().size() <= 1) {
                Map<String, Object> spec = new LinkedHashMap<>();
                spec.put("ticketCount", preset.get("ticket_count"));
                spec.put("mainCombinationId", main); spec.put("bonusCombinationId", bonus);
                Map<String, Object> counts = new LinkedHashMap<>();
                for (var row : allocations) counts.put(String.valueOf(row.get("play_type")), row.get("ticket_count"));
                spec.put("playTypeCounts", counts);
                Map<String, Object> request = new LinkedHashMap<>();
                request.put("gameModeId", game.getId()); request.put("ticketSpecs", List.of(spec));
                Object rangeValue = archive.get("sharedRange");
                if (rangeValue instanceof List<?> range && !range.isEmpty() && range.get(0) instanceof Map<?, ?> dates) {
                    request.put("startDate", dates.get("tier_range_start_date"));
                    request.put("endDate", dates.get("tier_range_end_date"));
                }
                request.put("favorFrequentlyDrawnNumbers", true);
                Object excluded = preset.get("exclude_last_draw_numbers");
                request.put("excludeLastDrawNumbers", excluded instanceof Number number ? number.intValue() != 0 : excluded);
                profile.setChoicesJson(mapper.writeValueAsString(request));
            } else warnings.add("Legacy preset cannot be restored automatically; its original fields are archived. Select new generation choices.");
        } else if (presets.size() > 1) {
            warnings.add("Multiple legacy presets have no last-used timestamp. None was selected automatically; originals are archived.");
        }
        migrateTickets(game.getId());
        profile.setLegacyArchiveJson(mapper.writeValueAsString(archive));
        profile.setMigrationWarningsJson(mapper.writeValueAsString(warnings));
        entities.persist(profile);
        return profile;
    }

    private void migrateTickets(Long gameId) {
        long after = 0;
        while (true) {
            var rows = jdbc.queryForList("""
                    select t.* from ticket t join saved_batch b on b.id = t.saved_batch_id
                    where b.game_mode_id = ? and t.id > ?
                    and (t.white_group_id is not null or t.red_group_id is not null)
                    order by t.id limit 200
                    """, gameId, after);
            if (rows.isEmpty()) return;
            for (var row : rows) {
                long ticketId = ((Number) row.get("id")).longValue();
                Map<String, Object> snapshot = new LinkedHashMap<>();
                Object original = row.get("original_generation_choices_json");
                if (original != null) {
                    try { snapshot.putAll(mapper.readValue(original.toString(), new TypeReference<Map<String, Object>>() {})); }
                    catch (RuntimeException error) { snapshot.put("legacyOriginalSnapshot", original.toString()); }
                }
                Long main = id(row.get("main_combination_id")), bonus = id(row.get("bonus_combination_id"));
                for (String pool : List.of("WHITE", "RED")) {
                    Long groupId = id(row.get(pool.equals("WHITE") ? "white_group_id" : "red_group_id"));
                    if (groupId == null) continue;
                    var old = group(groupId);
                    snapshot.put(pool.equals("WHITE") ? "legacyWhiteGroup" : "legacyRedGroup",
                            old == null ? Map.of("id", groupId, "missing", true) : jsonSafe(old));
                    int count = jdbc.queryForObject("select count(*) from ticket_pick where ticket_id = ? and pool_type = ?", Integer.class, ticketId, pool);
                    Long converted = convertGroup(groupId, gameId, pool, count);
                    if (pool.equals("WHITE") && main == null) main = converted;
                    if (pool.equals("RED") && bonus == null) bonus = converted;
                }
                jdbc.update("""
                        update ticket set main_combination_id = ?, bonus_combination_id = ?,
                        original_generation_choices_json = ?, white_group_id = null, red_group_id = null where id = ?
                        """, main, bonus, mapper.writeValueAsString(snapshot), ticketId);
                after = ticketId;
            }
        }
    }

    private Long convertGroup(Long groupId, Long gameId, String pool, int picks) {
        if (groupId == null) return null;
        var group = group(groupId);
        if (group == null || !"COUNT".equals(String.valueOf(group.get("group_mode")))
                || !gameId.equals(id(group.get("game_mode_id"))) || !pool.equals(String.valueOf(group.get("pool_type")))) return null;
        Integer hot = integer(group.get("hot_count")), mid = integer(group.get("mid_count")), cold = integer(group.get("cold_count"));
        if (picks < 1 || hot == null || mid == null || cold == null || hot < 0 || mid < 0 || cold < 0
                || (long) hot + mid + cold != picks) return null;
        jdbc.update("""
                insert into tier_combination (pick_count, hot_count, mid_count, cold_count) values (?, ?, ?, ?)
                on duplicate key update pick_count = values(pick_count)
                """, picks, hot, mid, cold);
        return jdbc.queryForObject("select id from tier_combination where pick_count=? and hot_count=? and mid_count=? and cold_count=?",
                Long.class, picks, hot, mid, cold);
    }

    private Map<String, Object> group(Long id) {
        if (!table("ticket_group")) return null;
        var rows = jdbc.queryForList("select * from ticket_group where id = ?", id);
        return rows.isEmpty() ? null : rows.get(0);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void resetForFormat(GameMode game) {
        initialize(game);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void deleteForGame(Long gameId) {
        if (table("generator_spec_play_type_count") && table("generator_spec"))
            jdbc.update("delete from generator_spec_play_type_count where generator_spec_id in (select id from generator_spec where game_mode_id = ?)", gameId);
        if (table("generator_spec")) jdbc.update("delete from generator_spec where game_mode_id = ?", gameId);
        if (table("ticket_group")) jdbc.update("delete from ticket_group where game_mode_id = ?", gameId);
        choices.findById(gameId).ifPresent(choices::delete);
        choices.flush();
    }

    private boolean table(String name) {
        return Boolean.TRUE.equals(jdbc.queryForObject("select count(*) > 0 from information_schema.tables where table_schema = database() and table_name = ?", Boolean.class, name));
    }
    private boolean column(String table, String name) {
        return Boolean.TRUE.equals(jdbc.queryForObject("select count(*) > 0 from information_schema.columns where table_schema = database() and table_name = ? and column_name = ?", Boolean.class, table, name));
    }
    private Long id(Object value) { return value instanceof Number number ? number.longValue() : null; }
    private Integer integer(Object value) { return value instanceof Number number ? number.intValue() : null; }
    private Map<String, Object> jsonSafe(Map<String, Object> row) {
        Map<String, Object> result = new LinkedHashMap<>();
        row.forEach((key, value) -> result.put(key, value instanceof java.util.Date || value instanceof java.time.temporal.TemporalAccessor ? value.toString() : value));
        return result;
    }
}
