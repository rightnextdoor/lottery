package com.lotteryapp.lottery.seed;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lotteryapp.common.exception.BadRequestException;
import com.lotteryapp.lottery.domain.gamemode.DrawDay;
import com.lotteryapp.lottery.domain.gamemode.GameMode;
import com.lotteryapp.lottery.domain.gamemode.GameModeStatus;
import com.lotteryapp.lottery.domain.gamemode.GameScope;
import com.lotteryapp.lottery.domain.jurisdiction.Jurisdiction;
import com.lotteryapp.lottery.domain.seed.SeedVersion;
import com.lotteryapp.lottery.domain.source.Source;
import com.lotteryapp.lottery.domain.source.SourceType;
import com.lotteryapp.lottery.dto.draw.request.GetCurrentFormatDrawsRequest;
import com.lotteryapp.lottery.dto.draw.request.GetLatestDrawRequest;
import com.lotteryapp.lottery.dto.rules.request.CreateRulesRequest;
import com.lotteryapp.lottery.dto.rules.request.UpdateRulesRequest;
import com.lotteryapp.lottery.dto.source.request.CreateSourceRequest;
import com.lotteryapp.lottery.dto.source.request.UpdateSourceRequest;
import com.lotteryapp.lottery.ingestion.IngestionService;
import com.lotteryapp.lottery.repository.DrawResultRepository;
import com.lotteryapp.lottery.repository.GameModeRepository;
import com.lotteryapp.lottery.repository.JurisdictionRepository;
import com.lotteryapp.lottery.repository.SeedVersionRepository;
import com.lotteryapp.lottery.repository.SourceRepository;
import com.lotteryapp.lottery.seed.model.GameModesSeedFile;
import com.lotteryapp.lottery.seed.model.SeedRegistryFile;
import com.lotteryapp.lottery.seed.model.SourcesSeedFile;
import com.lotteryapp.lottery.seed.model.StatesSeedFile;
import com.lotteryapp.lottery.service.DrawService;
import com.lotteryapp.lottery.service.GameModeService;
import com.lotteryapp.lottery.service.RulesService;
import com.lotteryapp.lottery.service.SourceService;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Component;

import java.io.InputStream;
import java.time.LocalDate;
import java.util.*;

@Component
@RequiredArgsConstructor
public class SeedLoaderRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(SeedLoaderRunner.class);

    private static final String REGISTRY_PATH = "classpath:seed/seed_registry.json";

    private final ResourceLoader resourceLoader;

    private final SeedVersionRepository seedVersionRepository;
    private final JurisdictionRepository jurisdictionRepository;
    private final GameModeRepository gameModeRepository;
    private final SourceRepository sourceRepository;
    private final com.lotteryapp.lottery.repository.SourceSeedSuppressionRepository suppressionRepository;
    private final com.lotteryapp.lottery.repository.GameSeedSuppressionRepository gameSuppressions;
    private final DrawResultRepository drawResultRepository;
    private final GameModeService gameModeService;

    private final SourceService sourceService;
    private final RulesService rulesService;
    private final DrawService drawService;

    private final IngestionService ingestionService;

    private final ObjectMapper objectMapper = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    @Override
    public void run(ApplicationArguments args) {
        SeedRunReport report = new SeedRunReport();

        Map<String, String> seedKeyToPath = loadRegistry(report);

        // Ensure DB rows exist for discovered seed keys (flexible, scalable)
        ensureSeedKeysExist(seedKeyToPath.keySet(), report);

        // Decide which seeds need to run
        SeedDecision statesDecision = getDecision(SeedKeys.STATES, seedKeyToPath, report);
        SeedDecision gameModesDecision = getDecision(SeedKeys.GAME_MODES, seedKeyToPath, report);
        SeedDecision sourcesDecision = getDecision(SeedKeys.SOURCES, seedKeyToPath, report);

        boolean ranStates = false;
        boolean ranGameModes = false;
        boolean ranSources = false;

        // Run only what needs to run (order is coded here)
        if (statesDecision.shouldRun) {
            ranStates = runStatesSeed(statesDecision, report);
        }

        if (gameModesDecision.shouldRun) {
            ranGameModes = runGameModesSeed(gameModesDecision, report);
        }

        if (sourcesDecision.shouldRun) {
            ranSources = runSourcesSeed(sourcesDecision, report);
        }

        // Enrichment runs only if GAME_MODES or SOURCES ran
        if (ranGameModes || ranSources) {
            runEnrichment(gameModesDecision, seedKeyToPath, report);
        }

        report.printSummary(log);
    }

    // -------------------------
    // Decisions + Registry
    // -------------------------

    private record SeedDecision(String seedKey, String path, java.math.BigDecimal fileVersion, java.math.BigDecimal dbVersion, boolean shouldRun) {}

    private static java.math.BigDecimal zeroVersion() {
        return new java.math.BigDecimal("0.0");
    }

    private static java.math.BigDecimal normalizeVersion(java.math.BigDecimal v) {
        if (v == null) return null;

        // Allow 1 or 1.0 or 1.1 (max 1 decimal place)
        java.math.BigDecimal stripped = v.stripTrailingZeros();
        if (stripped.scale() > 1) {
            // e.g., 1.12 is not allowed
            return null;
        }

        return v.setScale(1, java.math.RoundingMode.UNNECESSARY);
    }

    private Map<String, String> loadRegistry(SeedRunReport report) {
        Map<String, String> out = new HashMap<>();
        try {
            SeedRegistryFile registry = readJson(REGISTRY_PATH, SeedRegistryFile.class);
            if (registry.getSeeds() == null || registry.getSeeds().isEmpty()) {
                report.warn("REGISTRY", "seed_registry.json has no seeds");
                return out;
            }

            for (SeedRegistryFile.SeedRegistryEntry e : registry.getSeeds()) {
                if (e.getSeedKey() == null || e.getSeedKey().isBlank()) {
                    report.warn("REGISTRY", "Skipping registry entry with blank seedKey");
                    continue;
                }
                if (e.getPath() == null || e.getPath().isBlank()) {
                    report.warn("REGISTRY", "Skipping registry entry with blank path for seedKey=" + e.getSeedKey());
                    continue;
                }
                out.put(e.getSeedKey().trim().toUpperCase(), e.getPath().trim());
            }

            report.info("REGISTRY", "Loaded " + out.size() + " seed registry entries");
            return out;

        } catch (Exception ex) {
            report.error("REGISTRY", "Failed to load registry: " + ex.getMessage());
            return out;
        }
    }

    private void ensureSeedKeysExist(Set<String> seedKeys, SeedRunReport report) {
        for (String seedKey : seedKeys) {
            if (seedKey == null || seedKey.isBlank()) continue;

            boolean exists = seedVersionRepository.existsBySeedKeyIgnoreCase(seedKey);
            if (!exists) {
                SeedVersion sv = SeedVersion.builder()
                        .seedKey(seedKey.toUpperCase())
                        .schemaVersion(zeroVersion())
                        .build();
                seedVersionRepository.save(sv);
                report.info("SEED_VERSION", "Created SeedVersion row for seedKey=" + seedKey + " with schemaVersion=" + sv.getSchemaVersion());
            }
        }
    }

    private SeedDecision getDecision(String seedKey, Map<String, String> seedKeyToPath, SeedRunReport report) {
        String key = seedKey.toUpperCase();
        String path = seedKeyToPath.get(key);

        if (path == null) {
            report.error(key, "Missing from seed_registry.json");
            return new SeedDecision(key, null, zeroVersion(), zeroVersion(), false);
        }

        java.math.BigDecimal fileVersion = readSchemaVersion(key, path, report);
        if (fileVersion == null) {
            return new SeedDecision(key, path, zeroVersion(), zeroVersion(), false);
        }

        SeedVersion dbRow = seedVersionRepository.findBySeedKeyIgnoreCase(key)
                .orElseGet(() -> SeedVersion.builder().seedKey(key).schemaVersion(zeroVersion()).build());

        java.math.BigDecimal dbVersion = (dbRow.getSchemaVersion() == null) ? zeroVersion() : normalizeVersion(dbRow.getSchemaVersion());
        if (dbVersion == null) dbVersion = zeroVersion();

        if (fileVersion.compareTo(dbVersion) < 0) {
            report.error(key, "Seed file version is lower than DB version. fileVersion=" + fileVersion + ", dbVersion=" + dbVersion);
            return new SeedDecision(key, path, fileVersion, dbVersion, false);
        }

        boolean shouldRun = fileVersion.compareTo(dbVersion) > 0;
        report.info(key, "Decision: shouldRun=" + shouldRun + " (fileVersion=" + fileVersion + ", dbVersion=" + dbVersion + ")");
        return new SeedDecision(key, path, fileVersion, dbVersion, shouldRun);
    }

    private java.math.BigDecimal readSchemaVersion(String seedKey, String path, SeedRunReport report) {
        try {
            java.math.BigDecimal raw = switch (seedKey) {
                case SeedKeys.STATES -> readJson(path, StatesSeedFile.class).getSchemaVersion();
                case SeedKeys.GAME_MODES -> readJson(path, GameModesSeedFile.class).getSchemaVersion();
                case SeedKeys.SOURCES -> readJson(path, SourcesSeedFile.class).getSchemaVersion();
                default -> {
                    report.error(seedKey, "Unknown seedKey (no schemaVersion reader): " + seedKey);
                    yield null;
                }
            };

            java.math.BigDecimal normalized = normalizeVersion(raw);
            if (normalized == null) {
                report.error(seedKey, "Invalid schemaVersion (must be like 1 or 1.0 or 1.1): " + raw);
                return null;
            }
            return normalized;

        } catch (Exception ex) {
            report.error(seedKey, "Failed to read schemaVersion from " + path + ": " + ex.getMessage());
            return null;
        }
    }

    private void updateSeedVersion(String seedKey, java.math.BigDecimal newVersion, SeedRunReport report) {
        try {
            java.math.BigDecimal normalized = normalizeVersion(newVersion);
            if (normalized == null) {
                report.error(seedKey, "Failed to update SeedVersion: invalid version=" + newVersion);
                return;
            }

            SeedVersion sv = seedVersionRepository.findBySeedKeyIgnoreCase(seedKey)
                    .orElseGet(() -> SeedVersion.builder().seedKey(seedKey.toUpperCase()).schemaVersion(zeroVersion()).build());

            sv.setSchemaVersion(normalized);
            seedVersionRepository.save(sv);

            report.info(seedKey, "Updated SeedVersion to " + normalized);
        } catch (Exception ex) {
            report.error(seedKey, "Failed to update SeedVersion: " + ex.getMessage());
        }
    }

    private <T> T readJson(String location, Class<T> type) throws Exception {
        Resource res = resourceLoader.getResource(location);
        try (InputStream in = res.getInputStream()) {
            return objectMapper.readValue(in, type);
        }
    }

    // -------------------------
    // Seed Methods
    // -------------------------

    private boolean runStatesSeed(SeedDecision decision, SeedRunReport report) {
        String seedKey = decision.seedKey;
        try {
            StatesSeedFile file = readJson(decision.path, StatesSeedFile.class);

            if (file.getJurisdictions() == null) {
                report.warn(seedKey, "No jurisdictions found in seed file");
                updateSeedVersion(seedKey, decision.fileVersion, report);
                return true;
            }

            int upserts = 0;
            for (StatesSeedFile.JurisdictionSeed s : file.getJurisdictions()) {
                try {
                    String code = s.getCode() == null ? null : s.getCode().trim().toUpperCase();
                    if (code == null || code.isBlank()) {
                        report.warn(seedKey, "Skipping jurisdiction with blank code");
                        continue;
                    }

                    Jurisdiction j = jurisdictionRepository.findByCodeIgnoreCase(code)
                            .orElseGet(() -> Jurisdiction.builder().code(code).build());

                    if (s.getName() != null) j.setName(s.getName().trim());
                    j.setEnabled(Boolean.TRUE.equals(s.getEnabled()));

                    jurisdictionRepository.save(j);
                    upserts++;
                } catch (Exception exRow) {
                    report.error(seedKey, "Jurisdiction seed row failed: " + exRow.getMessage());
                }
            }

            report.info(seedKey, "Upserted jurisdictions: " + upserts);
            updateSeedVersion(seedKey, decision.fileVersion, report);
            return true;

        } catch (Exception ex) {
            report.error(seedKey, "Failed to run STATES seed: " + ex.getMessage());
            return false;
        }
    }

    private boolean runGameModesSeed(SeedDecision decision, SeedRunReport report) {
        String seedKey = decision.seedKey;

        int total = 0;
        int succeeded = 0;
        int failed = 0;
        int skipped = 0;

        try {
            GameModesSeedFile file;
            try {
                file = readJson(decision.path, GameModesSeedFile.class);
            } catch (Exception exParse) {
                report.exception(seedKey, "PARSE_JSON", "Failed to parse GAME_MODES seed: " + exParse.getMessage(), exParse);
                return false;
            }

            List<GameModeSeedRow> rows;
            try {
                rows = flattenGameModes(file, report);
            } catch (Exception exFlatten) {
                report.exception(seedKey, "FLATTEN", "Failed to flatten GAME_MODES seed: " + exFlatten.getMessage(), exFlatten);
                return false;
            }

            if (rows == null || rows.isEmpty()) {
                report.warn(seedKey, "VALIDATE", "GAME_MODES seed produced 0 rows; skipping version update");
                return false;
            }

            total = rows.size();

            for (GameModeSeedRow r : rows) {
                if (r == null) {
                    skipped++;
                    report.warn(seedKey, "ROW_VALIDATE", "Skipping null game mode row");
                    continue;
                }

                String modeKey = (r.modeKey == null) ? null : r.modeKey.trim();
                if (modeKey == null || modeKey.isBlank()) {
                    skipped++;
                    report.warn(seedKey, "ROW_VALIDATE", "Skipping game mode with blank modeKey");
                    continue;
                }

                String displayName = (r.displayName == null) ? null : r.displayName.trim();
                if (displayName == null || displayName.isBlank()) {
                    failed++;
                    report.error(seedKey, "ROW_VALIDATE", "Missing displayName (modeKey=" + modeKey + ")");
                    continue;
                }

                String scopeStr = (r.scope == null) ? null : r.scope.trim();
                if (scopeStr == null || scopeStr.isBlank()) {
                    failed++;
                    report.error(seedKey, "ROW_VALIDATE", "Missing scope (modeKey=" + modeKey + ")");
                    continue;
                }

                GameScope scope;
                try {
                    scope = GameScope.valueOf(scopeStr.toUpperCase(Locale.ROOT));
                } catch (Exception exScope) {
                    failed++;
                    report.exception(seedKey, "ROW_VALIDATE",
                            "Invalid scope='" + scopeStr + "' (modeKey=" + modeKey + ")", exScope);
                    continue;
                }

                // drawDays (must be present + valid)
                EnumSet<DrawDay> days = EnumSet.noneOf(DrawDay.class);
                if (r.drawDays != null) {
                    for (String d : r.drawDays) {
                        if (d == null || d.isBlank()) continue;
                        try {
                            days.add(DrawDay.valueOf(d.trim().toUpperCase(Locale.ROOT)));
                        } catch (Exception exDay) {
                            // unknown day -> treat row as failed (strict), because schedule matters
                            failed++;
                            report.exception(seedKey, "ROW_VALIDATE",
                                    "Invalid drawDay='" + d + "' (modeKey=" + modeKey + ")", exDay);
                            days.clear();
                            break;
                        }
                    }
                }

                if (days.isEmpty()) {
                    if (failed == 0 || days.isEmpty()) { // keep it simple; row is not usable
                        failed++;
                    }
                    report.error(seedKey, "ROW_VALIDATE", "Missing/empty drawDays (modeKey=" + modeKey + ")");
                    continue;
                }

                // Use service for upsert (service resolves Jurisdiction + enforces scope rules)
                if (gameSuppressions.existsById(modeKey)) { skipped++; continue; }
                try {
                    gameModeService.upsertFromSeed(
                            modeKey,
                            displayName,
                            scope,
                            r.jurisdictionCode,
                            days
                    );
                    gameModeService.applySeedDetails(modeKey, r.drawTimeSlots, r.availableStateCodes);
                    succeeded++;
                } catch (Exception exRow) {
                    failed++;
                    report.exception(seedKey, "UPSERT_ROW",
                            "GameMode seed row failed (modeKey=" + modeKey + "): " + exRow.getMessage(), exRow);
                }
            }

            report.info(seedKey, "GAME_MODES upsert done: total=" + total
                    + " succeeded=" + succeeded + " failed=" + failed + " skipped=" + skipped);

            if (failed == 0) {
                updateSeedVersion(seedKey, decision.fileVersion, report);
                return true;
            }

            report.warn(seedKey, "VERSION", "Not updating SeedVersion for GAME_MODES because failed=" + failed);
            return succeeded > 0;

        } catch (Exception ex) {
            report.exception(seedKey, "RUN_MODULE", "Failed to run GAME_MODES seed: " + ex.getMessage(), ex);
            return false;
        }
    }


    private boolean runSourcesSeed(SeedDecision decision, SeedRunReport report) {
        String seedKey = decision.seedKey;

        try {
            SourcesSeedFile file = readJson(decision.path, SourcesSeedFile.class);
            if (file.getSources() == null) {
                report.warn(seedKey, "No sources found in seed file");
                updateSeedVersion(seedKey, decision.fileVersion, report);
                return true;
            }

            int created = 0;
            int updated = 0;
            int skipped = 0;

            for (SourcesSeedFile.SourceSeed s : file.getSources()) {
                try {
                    if (s.getStateCode() == null || s.getStateCode().isBlank()) {
                        throw new BadRequestException("Source stateCode is required");
                    }
                    GameMode gm = null;
                    if (s.getModeKey() != null && !s.getModeKey().isBlank()) {
                        gm = gameModeRepository.findByModeKeyIgnoreCase(s.getModeKey())
                                .orElseThrow(() -> new BadRequestException("Missing game for " + s.getModeKey()));
                    }
                    Long gameId = gm == null ? null : gm.getId();
                    if (s.getEndpointKey() == null || s.getEndpointKey().isBlank()) {
                        throw new BadRequestException("Seed endpointKey is required");
                    }
                    if (suppressionRepository.existsById(s.getEndpointKey())) {
                        report.info(seedKey, "User-deleted source retained as removed: " + s.getEndpointKey());
                        continue;
                    }
                    Integer priority = s.getPriority();
                    if (priority == null) {
                        report.error(seedKey, "Skipping source: priority is null (modeKey=" + s.getModeKey() + ", stateCode=" + s.getStateCode() + ")");
                        skipped++;
                        continue;
                    }

                    Optional<Source> existing = sourceRepository.findByEndpointKey(s.getEndpointKey());
                    if (existing.isEmpty()) {
                        List<Source> legacy = sourceRepository.findByStateCodeIgnoreCaseAndGameModeIdAndParserKeyAndUrlTemplate(
                                s.getStateCode(), gameId, s.getParserKey(), s.getUrlTemplate()).stream()
                                .filter(row -> row.getEndpointKey() == null).toList();
                        if (legacy.size() > 1) throw new BadRequestException("Ambiguous legacy source; resolve duplicates first");
                        if (legacy.size() == 1) {
                            Source adopted = legacy.get(0);
                            adopted.setSourceKey(s.getSourceKey());
                            adopted.setEndpointKey(s.getEndpointKey());
                            // Existing configuration has unknown provenance. Preserve it as user-managed.
                            adopted.setUserModified(true);
                            existing = Optional.of(sourceRepository.save(adopted));
                        }
                    }

                    if (existing.isPresent()) {
                        // Update existing via service
                        UpdateSourceRequest req = new UpdateSourceRequest();
                        fillSourceRequest(req, s, gameId, report, seedKey);
                        sourceService.updateFromSeed(existing.get().getId(), req);
                        updated++;
                    } else {
                        CreateSourceRequest req = new CreateSourceRequest();
                        fillSourceRequest(req, s, gameId, report, seedKey);
                        sourceService.createFromSeed(req);
                        created++;
                    }

                } catch (Exception exRow) {
                    report.error(seedKey, "Source seed row failed (modeKey=" + s.getModeKey() + ", stateCode=" + s.getStateCode()
                            + ", priority=" + s.getPriority() + "): " + exRow.getMessage());
                    skipped++;
                }
            }

            report.info(seedKey, "Sources: created=" + created + ", updated=" + updated + ", skipped=" + skipped);
            if (skipped > 0) {
                report.warn(seedKey, "Source setup incomplete; successful rows retained, failed rows will retry on restart");
                return false;
            }
            updateSeedVersion(seedKey, decision.fileVersion, report);
            return true;

        } catch (Exception ex) {
            report.error(seedKey, "Failed to run SOURCES seed: " + ex.getMessage());
            return false;
        }
    }

    // -------------------------
    // Enrichment: rules + draws
    // -------------------------

    private void runEnrichment(SeedDecision gameModesDecision, Map<String, String> seedKeyToPath, SeedRunReport report) {
        // Use game_modes seed file to know the intended set of modes + which have seed rules.
        String gameModesPath = seedKeyToPath.get(SeedKeys.GAME_MODES);
        if (gameModesPath == null) {
            report.warn("ENRICH", "Skipping enrichment: missing GAME_MODES path in registry");
            return;
        }

        GameModesSeedFile gmFile;
        try {
            gmFile = readJson(gameModesPath, GameModesSeedFile.class);
        } catch (Exception ex) {
            report.error("ENRICH", "Skipping enrichment: failed to read game modes seed: " + ex.getMessage());
            return;
        }

        List<GameModeSeedRow> rows = flattenGameModes(gmFile, report);

        Map<String, GameModesSeedFile.RulesSeed> seedRulesByModeKey = new HashMap<>();
        for (GameModeSeedRow row : rows) {
            if (row.modeKey == null || row.modeKey.isBlank()) continue;
            seedRulesByModeKey.put(row.modeKey.toUpperCase(Locale.ROOT), row.rulesSeed);
        }

        int rulesAppliedOrCreated = 0;
        int skippedMissingMode = 0;
        int failed = 0;

        for (GameModeSeedRow row : rows) {
            String modeKey = row.modeKey;
            if (modeKey == null || modeKey.isBlank()) continue;

            GameMode mode = gameModeRepository.findByModeKeyIgnoreCase(modeKey).orElse(null);
            if (mode == null) {
                skippedMissingMode++;
                report.warn("ENRICH", "Skipping enrichment for missing GameMode modeKey=" + modeKey);
                continue;
            }

            try {
                GameModesSeedFile.RulesSeed seedRules = seedRulesByModeKey.get(modeKey.toUpperCase(Locale.ROOT));

                boolean changedOrCreated = ensureRules(mode, seedRules, report);
                if (changedOrCreated) {
                    rulesAppliedOrCreated++;
                }
            } catch (Exception ex) {
                failed++;
                report.error("ENRICH", "Rules enrichment failed for modeKey=" + modeKey + ": " + ex.getMessage());
            }
        }

        report.info("ENRICH",
                "Rules applied/created=" + rulesAppliedOrCreated
                        + ", skippedMissingMode=" + skippedMissingMode
                        + ", failed=" + failed);
    }

    private boolean ensureRules(GameMode mode, GameModesSeedFile.RulesSeed seedRules, SeedRunReport report) {
        String modeKey = mode.getModeKey();

        boolean hasAnySource = sourceRepository.existsByGameModeId(mode.getId());

        // If there are no sources, do not attempt official sync. Use seed rules if present, otherwise skip.
        if (!hasAnySource) {
            if (seedRules == null) {
                report.warn("ENRICH", "RULES_SKIP",
                        "No sources and no seed rules; skipping rules for modeKey=" + modeKey);
                return false;
            }

            try {
                applySeedRulesOnly(mode.getId(), seedRules);
                report.info("ENRICH", "Rules applied from seed (no sources) (modeKey=" + modeKey + ")");
                return true;
            } catch (Exception ex) {
                report.exception("ENRICH", "RULES_SEED_ONLY_FAILED",
                        "Seed rules apply failed (no sources) (modeKey=" + modeKey + "): " + ex.getMessage(), ex);
                return false;
            }
        }

        try {
            rulesService.upsertForSeed(mode.getId(), seedRules);
            report.info("ENRICH", "Rules upsert attempted (modeKey=" + modeKey + ")");
            return true;

        } catch (Exception ex) {
            // Source exists but official sync/create failed.
            // If seed rules exist, log the error and fallback to seed. Otherwise skip.
            if (seedRules == null) {
                report.exception("ENRICH", "RULES_FAILED_NO_SEED",
                        "Rules upsert failed and no seed rules available (modeKey=" + modeKey + "): " + ex.getMessage(), ex);
                return false;
            }

            report.exception("ENRICH", "RULES_OFFICIAL_FAILED",
                    "Official rules sync/create failed; falling back to seed (modeKey=" + modeKey + "): " + ex.getMessage(), ex);

            try {
                applySeedRulesOnly(mode.getId(), seedRules);
                report.info("ENRICH", "Rules applied from seed (fallback) (modeKey=" + modeKey + ")");
                return true;
            } catch (Exception ex2) {
                report.exception("ENRICH", "RULES_SEED_FALLBACK_FAILED",
                        "Seed rules fallback failed (modeKey=" + modeKey + "): " + ex2.getMessage(), ex2);
                return false;
            }
        }
    }


    // -------------------------
    // Helpers
    // -------------------------
    private void applySeedRulesOnly(Long gameModeId, GameModesSeedFile.RulesSeed seedRules) {
        rulesService.upsertForSeed(gameModeId, seedRules);
    }

    private static CreateRulesRequest buildCreateRulesRequestFromSeed(Long gameModeId, GameModesSeedFile.RulesSeed seed) {
        CreateRulesRequest req = new CreateRulesRequest();
        req.setGameModeId(gameModeId);

        LocalDate start = (seed.getFormatStartDate() == null)
                ? LocalDate.now()
                : LocalDate.parse(seed.getFormatStartDate());
        req.setFormatStartDate(start);

        req.setWhiteMin(seed.getWhiteMin());
        req.setWhiteMax(seed.getWhiteMax());
        req.setWhitePickCount(seed.getWhitePickCount());
        req.setWhiteOrdered(seed.getWhiteOrdered());
        req.setWhiteAllowRepeats(seed.getWhiteAllowRepeats());

        req.setRedMin(seed.getRedMin());
        req.setRedMax(seed.getRedMax());
        req.setRedPickCount(seed.getRedPickCount());
        req.setRedOrdered(seed.getRedOrdered());
        req.setRedAllowRepeats(seed.getRedAllowRepeats());
        return req;
    }

    private static UpdateRulesRequest buildUpdateRulesRequestFromSeed(Long gameModeId, GameModesSeedFile.RulesSeed seed) {
        UpdateRulesRequest req = new UpdateRulesRequest();
        req.setGameModeId(gameModeId);

        LocalDate start = (seed.getFormatStartDate() == null)
                ? LocalDate.now()
                : LocalDate.parse(seed.getFormatStartDate());
        req.setFormatStartDate(start);

        req.setWhiteMin(seed.getWhiteMin());
        req.setWhiteMax(seed.getWhiteMax());
        req.setWhitePickCount(seed.getWhitePickCount());
        req.setWhiteOrdered(seed.getWhiteOrdered());
        req.setWhiteAllowRepeats(seed.getWhiteAllowRepeats());

        req.setRedMin(seed.getRedMin());
        req.setRedMax(seed.getRedMax());
        req.setRedPickCount(seed.getRedPickCount());
        req.setRedOrdered(seed.getRedOrdered());
        req.setRedAllowRepeats(seed.getRedAllowRepeats());
        return req;
    }

    private static class GameModeSeedRow {
        final String modeKey;
        final String displayName;
        final String scope;
        final String jurisdictionCode;
        final List<String> drawDays;
        final GameModesSeedFile.RulesSeed rulesSeed;
        final java.util.List<com.lotteryapp.lottery.dto.gamemode.DrawTimeSlotDto> drawTimeSlots;
        final Set<String> availableStateCodes;

        GameModeSeedRow(String modeKey, String displayName, String scope, String jurisdictionCode, List<String> drawDays, GameModesSeedFile.RulesSeed rulesSeed,
                java.util.List<com.lotteryapp.lottery.dto.gamemode.DrawTimeSlotDto> drawTimeSlots,
                Set<String> availableStateCodes) {
            this.modeKey = modeKey;
            this.displayName = displayName;
            this.scope = scope;
            this.jurisdictionCode = jurisdictionCode;
            this.drawDays = drawDays;
            this.rulesSeed = rulesSeed;
            this.drawTimeSlots = drawTimeSlots;
            this.availableStateCodes = availableStateCodes;
        }
    }

    private List<GameModeSeedRow> flattenGameModes(GameModesSeedFile file, SeedRunReport report) {
        List<GameModeSeedRow> out = new ArrayList<>();

        if (file == null) return out;

        // Multi-state list
        if (file.getGameModes() != null) {
            for (GameModesSeedFile.GameModeSeed gm : file.getGameModes()) {
                out.add(new GameModeSeedRow(
                        gm.getModeKey(),
                        gm.getDisplayName(),
                        gm.getScope(),
                        gm.getJurisdictionCode(),
                        gm.getDrawDays(),
                        gm.getRules(), gm.getDrawTimeSlots(), gm.getAvailableStateCodes()
                ));
            }
        }

        // State-only blocks
        if (file.getStates() != null) {
            for (GameModesSeedFile.StateBlockSeed st : file.getStates()) {
                String stateCode = st.getJurisdictionCode();
                if (st.getStateOnlyGames() == null) continue;

                for (GameModesSeedFile.GameModeSeed gm : st.getStateOnlyGames()) {
                    out.add(new GameModeSeedRow(
                            gm.getModeKey(),
                            gm.getDisplayName(),
                            gm.getScope(),
                            stateCode,
                            gm.getDrawDays(),
                            gm.getRules(), gm.getDrawTimeSlots(), gm.getAvailableStateCodes()
                    ));
                }
            }
        }

        if (out.isEmpty()) {
            report.warn(SeedKeys.GAME_MODES, "No game modes found after flattening");
        }

        return out;
    }

    private void fillSourceRequest(Object reqObj, SourcesSeedFile.SourceSeed s, Long gameModeId, SeedRunReport report, String seedKey) {
        // CreateSourceRequest and UpdateSourceRequest share these setters in your DTO package.
        try {
            SourceType type = SourceType.valueOf(s.getSourceType());

            if (reqObj instanceof CreateSourceRequest req) {
                req.setSourceKey(s.getSourceKey());
                req.setEndpointKey(s.getEndpointKey());
                req.setStateCode(s.getStateCode());
                req.setGameModeId(gameModeId);
                req.setPriority(s.getPriority());
                req.setEnabled(Boolean.TRUE.equals(s.getEnabled()));
                req.setSourceType(type);
                req.setParserKey(s.getParserKey());
                req.setUrlTemplate(s.getUrlTemplate());

                req.setSupportsGameList(bool(s.getSupportsGameList()));
                req.setDrawLatest(bool(s.getSupportsDrawLatest()));
                req.setDrawByDate(bool(s.getSupportsDrawByDate()));
                req.setDrawHistory(bool(s.getSupportsDrawHistory()));
                req.setSupportsRules(bool(s.getSupportsRules()));
                req.setSupportsSchedule(bool(s.getSupportsSchedule()));
                req.setSupportsJackpotAmount(bool(s.getSupportsJackpotAmount()));
                req.setSupportsCashValue(bool(s.getSupportsCashValue()));
                req.setSupportsDrawTime(bool(s.getSupportsDrawTime()));
                req.setSupportsTimeZone(bool(s.getSupportsTimeZone()));
            } else if (reqObj instanceof UpdateSourceRequest req) {
                req.setSourceKey(s.getSourceKey());
                req.setEndpointKey(s.getEndpointKey());
                req.setStateCode(s.getStateCode());
                req.setGameModeId(gameModeId);
                req.setPriority(s.getPriority());
                req.setEnabled(Boolean.TRUE.equals(s.getEnabled()));
                req.setSourceType(type);
                req.setParserKey(s.getParserKey());
                req.setUrlTemplate(s.getUrlTemplate());

                req.setSupportsGameList(bool(s.getSupportsGameList()));
                req.setDrawLatest(bool(s.getSupportsDrawLatest()));
                req.setDrawByDate(bool(s.getSupportsDrawByDate()));
                req.setDrawHistory(bool(s.getSupportsDrawHistory()));
                req.setSupportsRules(bool(s.getSupportsRules()));
                req.setSupportsSchedule(bool(s.getSupportsSchedule()));
                req.setSupportsJackpotAmount(bool(s.getSupportsJackpotAmount()));
                req.setSupportsCashValue(bool(s.getSupportsCashValue()));
                req.setSupportsDrawTime(bool(s.getSupportsDrawTime()));
                req.setSupportsTimeZone(bool(s.getSupportsTimeZone()));
            } else {
                throw new BadRequestException("Unsupported source request type: " + reqObj.getClass().getName());
            }
        } catch (IllegalArgumentException exEnum) {
            report.error(seedKey, "Invalid sourceType enum: " + s.getSourceType());
            throw exEnum;
        }
    }

    private boolean bool(Boolean v) {
        return v != null && v;
    }
}
