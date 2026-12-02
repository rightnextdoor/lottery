package com.lotteryapp.lottery.ingestion;

import com.lotteryapp.lottery.domain.source.*;
import com.lotteryapp.lottery.ingestion.model.*;
import com.lotteryapp.lottery.repository.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import tools.jackson.databind.json.JsonMapper;

@Service
@RequiredArgsConstructor
public class IngestionAuditService {
    private final SourceIngestionAttemptRepository attempts;
    private final UnresolvedImportRecordRepository unresolved;
    private final JsonMapper mapper = JsonMapper.builder().build();

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void report(EndpointReport report) {
        SourceIngestionAttempt attempt = new SourceIngestionAttempt();
        attempt.setSourceId(report.sourceId()); attempt.setCreatedAt(report.fetchedAt());
        attempt.setReportJson(mapper.writeValueAsString(report)); attempts.save(attempt);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void unresolved(Long sourceId, Long gameId, IngestedDraw draw, String reason) {
        try {
            java.util.Map<String, Object> fields = new java.util.LinkedHashMap<>();
            fields.put("drawDate", draw.getDrawDate()); fields.put("drawSlot", draw.getDrawSlot());
            fields.put("whiteNumbers", draw.getWhiteNumbers()); fields.put("redNumbers", draw.getRedNumbers());
            fields.put("drawTimeLocal", draw.getDrawTimeLocal()); fields.put("drawTimeZoneId", draw.getDrawTimeZoneId());
            fields.put("multiplier", draw.getMultiplier()); fields.put("jackpotAmount", draw.getJackpotAmount()); fields.put("cashValue", draw.getCashValue());
            fields.put("sourceDetails", draw.getMeta());
            String data = mapper.writeValueAsString(fields);
            String fingerprint = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest((sourceId + ":" + gameId + ":" + data).getBytes(StandardCharsets.UTF_8)));
            if (unresolved.existsByFingerprint(fingerprint)) return;
            UnresolvedImportRecord record = new UnresolvedImportRecord();
            record.setSourceId(sourceId); record.setGameModeId(gameId); record.setFingerprint(fingerprint);
            record.setReason(reason.substring(0, Math.min(reason.length(), 500)));
            record.setDataJson(data); record.setFetchedAt(java.time.Instant.now()); unresolved.save(record);
        } catch (java.security.NoSuchAlgorithmException exception) { throw new IllegalStateException(exception); }
    }
}
