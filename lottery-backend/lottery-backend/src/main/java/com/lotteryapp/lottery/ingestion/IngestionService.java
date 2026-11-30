package com.lotteryapp.lottery.ingestion;

import com.lotteryapp.common.exception.BadRequestException;
import com.lotteryapp.common.exception.IngestionFailureException;
import com.lotteryapp.common.exception.IngestionFailureReason;
import com.lotteryapp.common.exception.NotFoundException;
import com.lotteryapp.lottery.domain.source.Source;
import com.lotteryapp.lottery.domain.source.SourceType;
import com.lotteryapp.lottery.ingestion.model.*;
import com.lotteryapp.lottery.ingestion.source.DrawSourceClient;
import com.lotteryapp.lottery.parser.*;
import com.lotteryapp.lottery.repository.SourceRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDate;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class IngestionService {

    private static final String MULTI = "MULTI";
    private static final Logger log = LoggerFactory.getLogger(IngestionService.class);

    private final SourceRepository sourceRepository;
    private final DrawSourceClient drawSourceClient;

    private final DrawParserRegistry drawParserRegistry;
    private final RulesParserRegistry rulesParserRegistry;
    private final ScheduleParserRegistry scheduleParserRegistry;
    private final GameListParserRegistry gameListParserRegistry;

    public IngestionService(
            SourceRepository sourceRepository,
            DrawSourceClient drawSourceClient,
            DrawParserRegistry drawParserRegistry,
            RulesParserRegistry rulesParserRegistry,
            ScheduleParserRegistry scheduleParserRegistry,
            GameListParserRegistry gameListParserRegistry
    ) {
        this.sourceRepository = sourceRepository;
        this.drawSourceClient = drawSourceClient;
        this.drawParserRegistry = drawParserRegistry;
        this.rulesParserRegistry = rulesParserRegistry;
        this.scheduleParserRegistry = scheduleParserRegistry;
        this.gameListParserRegistry = gameListParserRegistry;
    }

    // -----------------------------
    // DRAWS
    // -----------------------------

    public IngestedDraw ingestLatestDraw(Long gameModeId, String stateCode) {
        List<IngestedDraw> draws = ingestDraws(gameModeId, stateCode, null, IngestionCapability.DRAW_LATEST, null, null);
        return draws.stream()
                .max(Comparator.comparing(IngestedDraw::getDrawDate, Comparator.nullsLast(Comparator.naturalOrder())))
                .orElseThrow(() -> new NotFoundException("No draw found"));
    }

    public IngestedDraw ingestLatestDraw(Long gameModeId, String stateCode, String modeKey, IngestionIssueLog issueLog) {
        List<IngestedDraw> draws = ingestDraws(gameModeId, stateCode, modeKey, IngestionCapability.DRAW_LATEST, null, issueLog);
        return draws.stream()
                .max(Comparator.comparing(IngestedDraw::getDrawDate, Comparator.nullsLast(Comparator.naturalOrder())))
                .orElseThrow(() -> new NotFoundException("No draw found"));
    }

    public IngestedDraw ingestDrawByDate(Long gameModeId, String stateCode, LocalDate date) {
        if (date == null) throw new BadRequestException("date is required");
        List<IngestedDraw> draws = ingestDraws(gameModeId, stateCode, null, IngestionCapability.DRAW_BY_DATE, date, null);
        return draws.stream()
                .filter(d -> date.equals(d.getDrawDate()))
                .findFirst()
                .orElseThrow(() -> new NotFoundException("No draw found for date"));
    }

    public IngestedDraw ingestDrawByDate(Long gameModeId, String stateCode, String modeKey, LocalDate date, IngestionIssueLog issueLog) {
        if (date == null) throw new BadRequestException("date is required");
        List<IngestedDraw> draws = ingestDraws(gameModeId, stateCode, modeKey, IngestionCapability.DRAW_BY_DATE, date, issueLog);
        return draws.stream()
                .filter(d -> date.equals(d.getDrawDate()))
                .findFirst()
                .orElseThrow(() -> new NotFoundException("No draw found for date"));
    }

    public List<IngestedDraw> ingestDrawHistory(Long gameModeId, String stateCode) {
        return ingestDraws(gameModeId, stateCode, null, IngestionCapability.DRAW_HISTORY, null, null);
    }

    public List<IngestedDraw> ingestDrawHistory(Long gameModeId, String stateCode, String modeKey, IngestionIssueLog issueLog) {
        return ingestDraws(gameModeId, stateCode, modeKey, IngestionCapability.DRAW_HISTORY, null, issueLog);
    }

    private List<IngestedDraw> ingestDraws(
            Long gameModeId,
            String stateCode,
            String modeKey,
            IngestionCapability cap,
            LocalDate requestedDate,
            IngestionIssueLog issueLog
    ) {
        List<Source> sources = loadSources(gameModeId, stateCode);
        List<IngestionFailure.Attempt> attempts = new ArrayList<>();

        String st = normState(stateCode);
        String mk = safeModeKey(modeKey, gameModeId);

        for (Source src : sources) {
            if (!supports(src, cap)) continue;

            String url = expandUrl(src.getUrlTemplate(), requestedDate);
            if (url == null || url.isBlank()) {
                attempts.add(attempt(src, url, null, "urlTemplate expanded to blank"));
                recordFailure(issueLog, st, mk, cap, src, url, null,
                        IngestionIssueLog.AttemptStatus.CONFIG_ERROR,
                        "urlTemplate expanded to blank", null);
                continue;
            }

            DrawSourceClient.FetchedContent fetched = null;
            try {
                fetched = drawSourceClient.fetch(url, Map.of("Accept", acceptHeaderFor(src.getSourceType())));

                if (fetched.bytes() == null || fetched.bytes().length == 0) {
                    attempts.add(attempt(src, url, fetched, "Empty response body"));
                    recordFailure(issueLog, st, mk, cap, src, url, fetched,
                            IngestionIssueLog.AttemptStatus.EMPTY_RESPONSE,
                            "Empty response body", null);
                    continue;
                }

                DrawParser parser;
                try {
                    parser = drawParserRegistry.resolve(src.getSourceType(), src.getParserKey());
                } catch (Exception ex) {
                    attempts.add(attempt(src, url, fetched, safeMsg(ex)));
                    recordFailure(issueLog, st, mk, cap, src, url, fetched,
                            IngestionIssueLog.AttemptStatus.CONFIG_ERROR,
                            "No draw parser for parserKey=" + src.getParserKey(), ex);
                    continue;
                }

                List<IngestedDraw> parsed;
                try {
                    parsed = parser.parse(fetched.bytes(), gameModeId, st);
                } catch (Exception ex) {
                    attempts.add(attempt(src, url, fetched, safeMsg(ex)));
                    recordFailure(issueLog, st, mk, cap, src, url, fetched,
                            IngestionIssueLog.AttemptStatus.PARSE_ERROR,
                            safeMsg(ex), ex);
                    continue;
                }

                Instant now = Instant.now();
                for (IngestedDraw d : parsed) {
                    d.setGameModeId(gameModeId);
                    d.setStateCode(st);
                    d.setSourceId(src.getId());
                    d.setFetchedAt(now);
                    d.setMeta(mergeMeta(d.getMeta(), meta(src, fetched)));
                }

                if (requestedDate != null) {
                    parsed = parsed.stream().filter(d -> requestedDate.equals(d.getDrawDate())).toList();
                }

                if (!parsed.isEmpty()) {
                    recordSuccess(issueLog, st, mk, cap, src, fetched);
                    return parsed;
                }

                attempts.add(attempt(src, url, fetched, "Parsed but no matching draw found"));
                recordFailure(issueLog, st, mk, cap, src, url, fetched,
                        IngestionIssueLog.AttemptStatus.VALIDATION_ERROR,
                        "Parsed but no matching draw found", null);

                log.warn("Ingestion attempt produced no draws (cap={} modeId={} stateCode={} sourceId={} priority={} url={})",
                        cap.name(), gameModeId, st, src.getId(), src.getPriority(), url);

            } catch (Exception e) {
                attempts.add(attempt(src, url, fetched, safeMsg(e)));
                recordFailure(issueLog, st, mk, cap, src, url, fetched,
                        IngestionIssueLog.AttemptStatus.HTTP_ERROR,
                        safeMsg(e), e);

                log.warn("Ingestion attempt failed (cap={} modeId={} stateCode={} sourceId={} priority={} parserKey={} url={}): {}",
                        cap.name(), gameModeId, st, src.getId(), src.getPriority(), src.getParserKey(), url, safeMsg(e));
            }
        }

        throw ingestionFailure(
                "All draw sources failed",
                cap.name(),
                gameModeId,
                stateCode,
                attempts
        );
    }

    // -----------------------------
    // RULES
    // -----------------------------

    public IngestedRules ingestRules(Long gameModeId, String stateCode) {
        return ingestRules(gameModeId, stateCode, null, null);
    }

    public IngestedRules ingestRules(Long gameModeId, String stateCode, String modeKey, IngestionIssueLog issueLog) {
        List<Source> sources = loadSources(gameModeId, stateCode);
        List<IngestionFailure.Attempt> attempts = new ArrayList<>();

        String st = normState(stateCode);
        String mk = safeModeKey(modeKey, gameModeId);

        for (Source src : sources) {
            if (!src.isSupportsRules()) continue;

            String url = expandUrl(src.getUrlTemplate(), null);
            if (url == null || url.isBlank()) {
                attempts.add(attempt(src, url, null, "urlTemplate expanded to blank"));
                recordFailure(issueLog, st, mk, IngestionCapability.RULES, src, url, null,
                        IngestionIssueLog.AttemptStatus.CONFIG_ERROR, "urlTemplate expanded to blank", null);
                continue;
            }

            DrawSourceClient.FetchedContent fetched = null;
            try {
                fetched = drawSourceClient.fetch(url, Map.of("Accept", acceptHeaderFor(src.getSourceType())));

                if (fetched.bytes() == null || fetched.bytes().length == 0) {
                    attempts.add(attempt(src, url, fetched, "Empty response body"));
                    recordFailure(issueLog, st, mk, IngestionCapability.RULES, src, url, fetched,
                            IngestionIssueLog.AttemptStatus.EMPTY_RESPONSE, "Empty response body", null);
                    continue;
                }

                RulesParser parser;
                try {
                    parser = rulesParserRegistry.resolve(src.getSourceType(), src.getParserKey());
                } catch (Exception ex) {
                    attempts.add(attempt(src, url, fetched, safeMsg(ex)));
                    recordFailure(issueLog, st, mk, IngestionCapability.RULES, src, url, fetched,
                            IngestionIssueLog.AttemptStatus.CONFIG_ERROR,
                            "No rules parser for parserKey=" + src.getParserKey(), ex);
                    continue;
                }

                IngestedRules rules;
                try {
                    rules = parser.parse(fetched.bytes(), gameModeId, st);
                } catch (Exception ex) {
                    attempts.add(attempt(src, url, fetched, safeMsg(ex)));
                    recordFailure(issueLog, st, mk, IngestionCapability.RULES, src, url, fetched,
                            IngestionIssueLog.AttemptStatus.PARSE_ERROR, safeMsg(ex), ex);
                    continue;
                }

                rules.setGameModeId(gameModeId);
                rules.setStateCode(st);
                rules.setSourceId(src.getId());
                rules.setFetchedAt(Instant.now());
                rules.setMeta(mergeMeta(rules.getMeta(), meta(src, fetched)));

                recordSuccess(issueLog, st, mk, IngestionCapability.RULES, src, fetched);
                return rules;

            } catch (Exception e) {
                attempts.add(attempt(src, url, fetched, safeMsg(e)));
                recordFailure(issueLog, st, mk, IngestionCapability.RULES, src, url, fetched,
                        IngestionIssueLog.AttemptStatus.HTTP_ERROR, safeMsg(e), e);
            }
        }

        throw ingestionFailure(
                "All rules sources failed",
                IngestionCapability.RULES.name(),
                gameModeId,
                stateCode,
                attempts
        );
    }

    // -----------------------------
    // SCHEDULE
    // -----------------------------

    public IngestedSchedule ingestSchedule(Long gameModeId, String stateCode) {
        return ingestSchedule(gameModeId, stateCode, null, null);
    }

    public IngestedSchedule ingestSchedule(Long gameModeId, String stateCode, String modeKey, IngestionIssueLog issueLog) {
        List<Source> sources = loadSources(gameModeId, stateCode);
        List<IngestionFailure.Attempt> attempts = new ArrayList<>();

        String st = normState(stateCode);
        String mk = safeModeKey(modeKey, gameModeId);

        for (Source src : sources) {
            if (!src.isSupportsSchedule()) continue;

            String url = expandUrl(src.getUrlTemplate(), null);
            if (url == null || url.isBlank()) {
                attempts.add(attempt(src, url, null, "urlTemplate expanded to blank"));
                recordFailure(issueLog, st, mk, IngestionCapability.SCHEDULE, src, url, null,
                        IngestionIssueLog.AttemptStatus.CONFIG_ERROR, "urlTemplate expanded to blank", null);
                continue;
            }

            DrawSourceClient.FetchedContent fetched = null;
            try {
                fetched = drawSourceClient.fetch(url, Map.of("Accept", acceptHeaderFor(src.getSourceType())));

                if (fetched.bytes() == null || fetched.bytes().length == 0) {
                    attempts.add(attempt(src, url, fetched, "Empty response body"));
                    recordFailure(issueLog, st, mk, IngestionCapability.SCHEDULE, src, url, fetched,
                            IngestionIssueLog.AttemptStatus.EMPTY_RESPONSE, "Empty response body", null);
                    continue;
                }

                ScheduleParser parser;
                try {
                    parser = scheduleParserRegistry.resolve(src.getSourceType(), src.getParserKey());
                } catch (Exception ex) {
                    attempts.add(attempt(src, url, fetched, safeMsg(ex)));
                    recordFailure(issueLog, st, mk, IngestionCapability.SCHEDULE, src, url, fetched,
                            IngestionIssueLog.AttemptStatus.CONFIG_ERROR,
                            "No schedule parser for parserKey=" + src.getParserKey(), ex);
                    continue;
                }

                IngestedSchedule sched;
                try {
                    sched = parser.parse(fetched.bytes(), gameModeId, st);
                } catch (Exception ex) {
                    attempts.add(attempt(src, url, fetched, safeMsg(ex)));
                    recordFailure(issueLog, st, mk, IngestionCapability.SCHEDULE, src, url, fetched,
                            IngestionIssueLog.AttemptStatus.PARSE_ERROR, safeMsg(ex), ex);
                    continue;
                }

                sched.setGameModeId(gameModeId);
                sched.setStateCode(st);
                sched.setSourceId(src.getId());
                sched.setFetchedAt(Instant.now());
                sched.setMeta(mergeMeta(sched.getMeta(), meta(src, fetched)));

                recordSuccess(issueLog, st, mk, IngestionCapability.SCHEDULE, src, fetched);
                return sched;

            } catch (Exception e) {
                attempts.add(attempt(src, url, fetched, safeMsg(e)));
                recordFailure(issueLog, st, mk, IngestionCapability.SCHEDULE, src, url, fetched,
                        IngestionIssueLog.AttemptStatus.HTTP_ERROR, safeMsg(e), e);
            }
        }

        throw ingestionFailure(
                "All schedule sources failed",
                IngestionCapability.SCHEDULE.name(),
                gameModeId,
                stateCode,
                attempts
        );
    }

    // -----------------------------
    // GAME LIST
    // -----------------------------

    public IngestedGameList ingestGameList(String stateCode) {
        return ingestGameList(stateCode, null);
    }

    public IngestedGameList ingestGameList(String stateCode, IngestionIssueLog issueLog) {
        String st = normState(stateCode);
        if (st == null) throw new BadRequestException("stateCode is required");

        List<Source> sources = sourceRepository.findAll().stream()
                .filter(Source::isEnabled)
                .filter(s -> {
                    String sc = s.getStateCode();
                    if (sc == null) return false;
                    String norm = sc.trim().toUpperCase(Locale.ROOT);
                    return norm.equals(st) || norm.equals(MULTI);
                })
                .filter(Source::isSupportsGameList)
                .sorted(Comparator.comparingInt(Source::getPriority))
                .collect(Collectors.toList());

        if (sources.isEmpty()) {
            throw new IngestionFailureException(
                    "No enabled game catalog source is configured for state " + st,
                    IngestionFailureReason.SOURCE_NOT_CONFIGURED,
                    buildFailureDetails(IngestionCapability.GAME_LIST.name(), null, st, List.of())
            );
        }

        List<IngestionFailure.Attempt> attempts = new ArrayList<>();
        String mk = "GAME_LIST";

        for (Source src : sources) {
            String url = expandUrl(src.getUrlTemplate(), null);
            if (url == null || url.isBlank()) {
                attempts.add(attempt(src, url, null, "urlTemplate expanded to blank"));
                recordFailure(issueLog, st, mk, IngestionCapability.GAME_LIST, src, url, null,
                        IngestionIssueLog.AttemptStatus.CONFIG_ERROR, "urlTemplate expanded to blank", null);
                continue;
            }

            DrawSourceClient.FetchedContent fetched = null;
            try {
                fetched = drawSourceClient.fetch(url, Map.of("Accept", acceptHeaderFor(src.getSourceType())));

                if (fetched.bytes() == null || fetched.bytes().length == 0) {
                    attempts.add(attempt(src, url, fetched, "Empty response body"));
                    recordFailure(issueLog, st, mk, IngestionCapability.GAME_LIST, src, url, fetched,
                            IngestionIssueLog.AttemptStatus.EMPTY_RESPONSE, "Empty response body", null);
                    continue;
                }

                GameListParser parser;
                try {
                    parser = gameListParserRegistry.resolve(src.getSourceType(), src.getParserKey());
                } catch (Exception ex) {
                    attempts.add(attempt(src, url, fetched, safeMsg(ex)));
                    recordFailure(issueLog, st, mk, IngestionCapability.GAME_LIST, src, url, fetched,
                            IngestionIssueLog.AttemptStatus.CONFIG_ERROR,
                            "No game list parser for parserKey=" + src.getParserKey(), ex);
                    continue;
                }

                IngestedGameList list;
                try {
                    list = parser.parse(fetched.bytes(), st);
                } catch (Exception ex) {
                    attempts.add(attempt(src, url, fetched, safeMsg(ex)));
                    recordFailure(issueLog, st, mk, IngestionCapability.GAME_LIST, src, url, fetched,
                            IngestionIssueLog.AttemptStatus.PARSE_ERROR, safeMsg(ex), ex);
                    continue;
                }

                list.setStateCode(st);
                list.setSourceId(src.getId());
                list.setFetchedAt(Instant.now());
                list.setMeta(mergeMeta(list.getMeta(), meta(src, fetched)));

                recordSuccess(issueLog, st, mk, IngestionCapability.GAME_LIST, src, fetched);
                return list;

            } catch (Exception e) {
                attempts.add(attempt(src, url, fetched, safeMsg(e)));
                recordFailure(issueLog, st, mk, IngestionCapability.GAME_LIST, src, url, fetched,
                        IngestionIssueLog.AttemptStatus.HTTP_ERROR, safeMsg(e), e);
            }
        }

        throw new IngestionFailureException(
                "Unable to retrieve the game catalog for state " + st + " from the configured sources",
                IngestionFailureReason.SOURCES_FAILED,
                buildFailureDetails(IngestionCapability.GAME_LIST.name(), null, st, attempts)
        );
    }

    // -----------------------------
    // helpers
    // -----------------------------

    private List<Source> loadSources(Long gameModeId, String stateCode) {
        if (gameModeId == null) throw new BadRequestException("gameModeId is required");
        String st = normState(stateCode);
        if (st == null) throw new BadRequestException("stateCode is required");

        return sourceRepository.findByStateCodeInAndGameModeIdAndEnabledOrderByPriorityAsc(
                List.of(st, MULTI),
                gameModeId,
                true
        );
    }

    private static boolean supports(Source s, IngestionCapability cap) {
        return switch (cap) {
            case DRAW_LATEST -> s.isDrawLatest();
            case DRAW_BY_DATE -> s.isDrawByDate();
            case DRAW_HISTORY -> s.isDrawHistory();
            case GAME_LIST -> s.isSupportsGameList();
            case RULES -> s.isSupportsRules();
            case SCHEDULE -> s.isSupportsSchedule();
        };
    }

    private static String expandUrl(String template, LocalDate date) {
        if (template == null) return null;
        String out = template;
        if (date != null) out = out.replace("{date}", date.toString());
        out = out.replace("{limit}", "5000");
        return out;
    }

    private static String normState(String stateCode) {
        if (stateCode == null) return null;
        String s = stateCode.trim().toUpperCase(Locale.ROOT);
        return s.isBlank() ? null : s;
    }

    private static String safeModeKey(String modeKey, Long gameModeId) {
        String mk = (modeKey == null) ? null : modeKey.trim();
        if (mk != null && !mk.isBlank()) return mk.toUpperCase(Locale.ROOT);
        return (gameModeId == null) ? "UNKNOWN" : ("MODE_ID_" + gameModeId);
    }

    private static String acceptHeaderFor(SourceType type) {
        return switch (type) {
            case CSV -> "text/csv,*/*;q=0.8";
            case PDF -> "application/pdf,*/*;q=0.8";
            case JSON, API -> "application/json,*/*;q=0.8";
            case HTML -> "text/html,*/*;q=0.8";
        };
    }

    private static Map<String, Object> meta(Source src, DrawSourceClient.FetchedContent fetched) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("sourceType", src.getSourceType().name());
        m.put("parserKey", src.getParserKey());
        m.put("url", src.getUrlTemplate());
        m.put("finalUrl", fetched.finalUrl());
        m.put("statusCode", fetched.statusCode());
        m.put("contentType", fetched.contentType());
        m.put("priority", src.getPriority());
        return m;
    }

    private static Map<String, Object> mergeMeta(Map<String, Object> parserMeta, Map<String, Object> ingestionMeta) {
        if (parserMeta == null && ingestionMeta == null) return null;
        if (parserMeta == null) return new LinkedHashMap<>(ingestionMeta);

        Map<String, Object> merged = new LinkedHashMap<>(parserMeta);
        if (ingestionMeta == null) return merged;

        for (Map.Entry<String, Object> e : ingestionMeta.entrySet()) {
            String key = e.getKey();
            if (key == null) continue;

            if (!merged.containsKey(key)) {
                merged.put(key, e.getValue());
                continue;
            }

            // Don’t overwrite parser fields: keep them and store ingestion value under an "ingestion_" key.
            String alt = "ingestion_" + key;
            if (!merged.containsKey(alt)) {
                merged.put(alt, e.getValue());
            }
        }

        return merged;
    }

    private static IngestionFailure.Attempt attempt(Source src, String url, DrawSourceClient.FetchedContent fetched, String errorMsg) {
        return IngestionFailure.Attempt.builder()
                .sourceId(src.getId())
                .priority(src.getPriority())
                .sourceType(src.getSourceType().name())
                .parserKey(src.getParserKey())
                .url(url)
                .finalUrl(fetched == null ? null : fetched.finalUrl())
                .statusCode(fetched == null ? null : fetched.statusCode())
                .contentType(fetched == null ? null : fetched.contentType())
                .errorMessage(errorMsg)
                .build();
    }

    private static void recordSuccess(
            IngestionIssueLog issueLog,
            String stateCode,
            String modeKey,
            IngestionCapability capability,
            Source src,
            DrawSourceClient.FetchedContent fetched
    ) {
        if (issueLog == null) return;

        String resolvedUrl = (fetched != null && fetched.finalUrl() != null) ? fetched.finalUrl() : src.getUrlTemplate();
        issueLog.recordSuccess(
                stateCode,
                modeKey,
                capability,
                src.getPriority(),
                src.getSourceType().name(),
                src.getParserKey(),
                resolvedUrl
        );
    }

    private static void recordFailure(
            IngestionIssueLog issueLog,
            String stateCode,
            String modeKey,
            IngestionCapability capability,
            Source src,
            String expandedUrl,
            DrawSourceClient.FetchedContent fetched,
            IngestionIssueLog.AttemptStatus status,
            String message,
            Throwable ex
    ) {
        if (issueLog == null) return;

        String resolvedUrl = null;
        if (fetched != null && fetched.finalUrl() != null) resolvedUrl = fetched.finalUrl();
        else if (expandedUrl != null) resolvedUrl = expandedUrl;
        else resolvedUrl = src.getUrlTemplate();

        issueLog.recordFailure(
                stateCode,
                modeKey,
                capability,
                src.getPriority(),
                src.getSourceType().name(),
                src.getParserKey(),
                resolvedUrl,
                status,
                message,
                ex
        );
    }

    private static Map<String, Object> buildFailureDetails(
            String capability,
            Long gameModeId,
            String stateCode,
            List<IngestionFailure.Attempt> attempts
    ) {
        Map<String, Object> details = new LinkedHashMap<>();
        if (capability != null && !capability.isBlank()) details.put("capability", capability);
        if (gameModeId != null) details.put("gameModeId", gameModeId);
        String st = normState(stateCode);
        if (st != null) details.put("stateCode", st);
        if (attempts != null && !attempts.isEmpty()) details.put("attempts", attempts);
        return details;
    }

    private static IngestionFailureException ingestionFailure(
            String message,
            String capability,
            Long gameModeId,
            String stateCode,
            List<IngestionFailure.Attempt> attempts
    ) {
        return new IngestionFailureException(
                message,
                IngestionFailureReason.CHECK_BACK_LATER,
                IngestionFailureReason.CHECK_BACK_LATER.name(),
                buildFailureDetails(capability, gameModeId, stateCode, attempts)
        );
    }

    private static String safeMsg(Exception e) {
        if (e == null) return null;
        String msg = e.getMessage();
        if (msg == null || msg.isBlank()) return e.getClass().getSimpleName();
        return msg.length() > 300 ? msg.substring(0, 300) : msg;
    }
}
