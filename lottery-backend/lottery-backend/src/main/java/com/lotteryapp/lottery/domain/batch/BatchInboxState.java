package com.lotteryapp.lottery.domain.batch;

import jakarta.persistence.*;
import lombok.*;

@Entity @Table(name = "batch_inbox_state")
@Getter @Setter @NoArgsConstructor
public class BatchInboxState {
    @Id private Long id;
    private long arrivalRevision;
    private long acknowledgedRevision;
}
