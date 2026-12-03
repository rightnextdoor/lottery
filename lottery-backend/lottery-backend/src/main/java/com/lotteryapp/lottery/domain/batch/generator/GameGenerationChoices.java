package com.lotteryapp.lottery.domain.batch.generator;

import jakarta.persistence.*;
import lombok.*;

@Entity @Table(name = "game_generation_choices")
@Getter @Setter @NoArgsConstructor
public class GameGenerationChoices {
    @Id
    private Long gameModeId;
    private long formatVersion;
    @Column(nullable = false)
    private long revision;
    @Column(columnDefinition = "LONGTEXT")
    private String choicesJson;
    @Column(columnDefinition = "LONGTEXT")
    private String legacyArchiveJson;
    @Column(columnDefinition = "TEXT")
    private String migrationWarningsJson;
}
