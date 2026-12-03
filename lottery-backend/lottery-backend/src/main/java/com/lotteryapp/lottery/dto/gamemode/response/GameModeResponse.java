package com.lotteryapp.lottery.dto.gamemode.response;

import com.lotteryapp.lottery.dto.gamemode.DrawTimeSlotDto;
import java.util.List;
import com.lotteryapp.lottery.service.DrawScheduleService.ScheduledDraw;

import com.lotteryapp.lottery.domain.gamemode.DrawDay;
import com.lotteryapp.lottery.domain.gamemode.GameModeStatus;
import com.lotteryapp.lottery.domain.gamemode.GameScope;
import lombok.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Set;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class GameModeResponse {

    private Long id;
    private com.lotteryapp.lottery.domain.gamemode.GameOwnership ownership;
    private com.lotteryapp.lottery.domain.gamemode.GameLifecycle lifecycle;
    private String setupStatus;
    private String informationCheckError;
    private java.util.Map<String, Object> informationCheckDetails;
    private java.time.Instant lastInformationCheckAt;
    private String pendingOfficialInfoJson;
    private Set<String> manualFields;
    private List<GameFieldConflictResponse> fieldConflicts;
    private com.lotteryapp.lottery.dto.draw.response.HistoryImportResponse historyImport;
    private List<com.lotteryapp.lottery.dto.gamemode.DrawSchedulePeriodDto> drawScheduleHistory;

    private String modeKey;

    private String displayName;

    private GameScope scope;

    private String jurisdictionCode;

    private Long rulesId;
    private com.lotteryapp.lottery.dto.rules.response.RulesReadinessResponse rulesReadiness;
    private String prizeReferenceUrl;


    private Set<DrawDay> drawDays;

    private LocalDate nextDrawDate;

    private LocalTime drawTimeLocal;
    private String drawTimeZoneId;

    private LocalDate latestDrawDate;
    private String latestDrawSlot;
    private boolean stateAvailabilityKnown;
    private String latestWhiteWinningCsv;
    private String latestRedWinningCsv;

    private BigDecimal latestJackpotAmount;
    private BigDecimal latestCashValue;

    private GameModeStatus status;
    private List<DrawTimeSlotDto> drawTimeSlots;
    private Set<String> availableStateCodes;
    private long formatVersion;
    private ScheduledDraw nextDraw;
}
