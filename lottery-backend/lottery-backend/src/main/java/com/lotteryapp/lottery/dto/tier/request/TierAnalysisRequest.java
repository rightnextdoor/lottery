package com.lotteryapp.lottery.dto.tier.request;

import jakarta.validation.constraints.*;
import lombok.*;
import java.time.LocalDate;

@Data @NoArgsConstructor
public class TierAnalysisRequest {
    @NotNull @Positive
    private Long gameModeId;
    private LocalDate startDate;
    private LocalDate endDate;
    private String drawSlot;
    @Min(0)
    private Integer pageNumber = 0;
    @Min(1) @Max(100)
    private Integer pageSize = 20;

    public int getPageNumber() {
        return pageNumber == null ? 0 : pageNumber;
    }

    public int getPageSize() {
        return pageSize == null ? 20 : pageSize;
    }
}
