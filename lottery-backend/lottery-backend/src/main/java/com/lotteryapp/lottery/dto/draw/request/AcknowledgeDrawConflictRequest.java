package com.lotteryapp.lottery.dto.draw.request;

import jakarta.validation.constraints.NotNull;
import lombok.*;

@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class AcknowledgeDrawConflictRequest {
    private Long expectedRevision;
    @NotNull private Long conflictId;
}
