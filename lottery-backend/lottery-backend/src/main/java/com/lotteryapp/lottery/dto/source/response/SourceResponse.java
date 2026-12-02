package com.lotteryapp.lottery.dto.source.response;

import com.lotteryapp.lottery.domain.source.SourceType;
import lombok.*;

import java.time.Instant;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SourceResponse {

    private Long id;
    private com.lotteryapp.lottery.ingestion.model.EndpointReport lastAttempt;
    private String sourceKey;
    private String endpointKey;
    private boolean userModified;
    private java.util.List<SourceCapabilityHealthResponse> capabilityHealth;

    private String stateCode;
    private Long gameModeId;

    private int priority;
    private boolean enabled;

    private SourceType sourceType;
    private String parserKey;
    private String urlTemplate;

    // capabilities
    private boolean supportsGameList;
    private boolean drawLatest;
    private boolean drawByDate;
    private boolean drawHistory;
    private boolean supportsRules;
    private boolean supportsSchedule;
    private boolean supportsJackpotAmount;
    private boolean supportsCashValue;
    private boolean supportsDrawTime;
    private boolean supportsTimeZone;

    private Instant createdAt;
    private Instant updatedAt;
}
