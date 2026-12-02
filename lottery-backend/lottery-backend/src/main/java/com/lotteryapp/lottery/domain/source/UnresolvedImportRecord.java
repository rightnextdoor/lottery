package com.lotteryapp.lottery.domain.source;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "unresolved_import_record", uniqueConstraints = @UniqueConstraint(name = "uk_import_fingerprint", columnNames = "fingerprint"))
@Getter @Setter @NoArgsConstructor
public class UnresolvedImportRecord {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    private Long sourceId;
    private Long gameModeId;
    @Column(nullable = false, length = 64) private String fingerprint;
    @Column(nullable = false, length = 500) private String reason;
    @Column(columnDefinition = "TEXT", nullable = false) private String dataJson;
    @Column(nullable = false) private Instant fetchedAt;
}
