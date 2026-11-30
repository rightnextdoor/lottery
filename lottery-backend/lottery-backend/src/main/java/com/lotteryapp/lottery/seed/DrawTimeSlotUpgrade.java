package com.lotteryapp.lottery.seed;

import lombok.RequiredArgsConstructor;
import org.springframework.boot.*;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
@RequiredArgsConstructor
public class DrawTimeSlotUpgrade implements ApplicationRunner {
    private final JdbcTemplate jdbc;

    @Override
    public void run(ApplicationArguments _arguments) {
        jdbc.update("update draw_result d join game_mode g on g.id = d.game_mode_id "
                + "set d.draw_time_local = g.draw_time_local "
                + "where d.draw_time_local is null and d.draw_slot = 'DEFAULT' and g.draw_time_local is not null");
        Integer oldIndex = jdbc.queryForObject(
                "select count(*) from information_schema.statistics where table_schema = database() "
                        + "and table_name = 'draw_result' and index_name = 'uk_draw_game_date'", Integer.class);
        if (oldIndex == null || oldIndex == 0) return;
        jdbc.update("update draw_result set draw_slot = 'DEFAULT' where draw_slot is null or draw_slot = ''");
        Integer slotIndex = jdbc.queryForObject(
                "select count(*) from information_schema.statistics where table_schema = database() "
                        + "and table_name = 'draw_result' and index_name = 'uk_draw_game_date_slot' "
                        + "and non_unique = 0", Integer.class);
        if (slotIndex == null || slotIndex == 0) {
            jdbc.execute("alter table draw_result add constraint uk_draw_game_date_slot "
                    + "unique (game_mode_id, draw_date, draw_slot)");
        }
        jdbc.execute("alter table draw_result drop index uk_draw_game_date");
    }
}
