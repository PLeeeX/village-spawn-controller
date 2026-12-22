package com.spawnvillage.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.spawnvillage.SpawnVillageMod;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * Manages config/spawnvillage.json with default generation, strict validation,
 * validated backup (config/spawnvillage.json.bak), and atomic reload support.
 */
public final class SpawnVillageConfigManager {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
	private static final String FILE_NAME = "spawnvillage.json";
	private static final String BACKUP_FILE_NAME = "spawnvillage.json.bak";

	private static volatile SpawnVillageConfig activeConfig = new SpawnVillageConfig();
	private static volatile Path configPathOverride = null;
	private static volatile boolean lastValidationPassed = true;
	private static volatile String lastValidationMessage = "OK";
	private static volatile int rejectedOperationCount = 0;

	public record DiagnosticState(
		boolean lastValidationPassed,
		String lastValidationMessage,
		boolean backupFileExists,
		int rejectedOperationCount
	) {
	}

	private SpawnVillageConfigManager() {
	}

	public static synchronized void setConfigPathForTests(Path pathOverride) {
		configPathOverride = pathOverride;
		activeConfig = new SpawnVillageConfig();
		lastValidationPassed = true;
		lastValidationMessage = "OK";
		rejectedOperationCount = 0;
	}

	public static Path getConfigPath() {
		if (configPathOverride != null) {
			return configPathOverride;
		}
		return FabricLoader.getInstance().getConfigDir().resolve(FILE_NAME);
	}

	public static Path getBackupPath() {
		Path cfgPath = getConfigPath();
		Path parent = cfgPath.getParent();
		return parent == null ? Path.of(BACKUP_FILE_NAME) : parent.resolve(BACKUP_FILE_NAME);
	}

	public static SpawnVillageConfig get() {
		return activeConfig;
	}

	public static DiagnosticState getDiagnosticState() {
		return new DiagnosticState(
			lastValidationPassed,
			lastValidationMessage,
			Files.exists(getBackupPath()),
			rejectedOperationCount
		);
	}

	public static synchronized ConfigOperationResult loadOrCreate() {
		Path path = getConfigPath();
		try {
			if (path.getParent() != null) {
				Files.createDirectories(path.getParent());
			}
		} catch (IOException e) {
			lastValidationPassed = false;
			lastValidationMessage = "Failed to create config directory: " + e.getMessage();
			rejectedOperationCount++;
			SpawnVillageMod.LOGGER.error("Failed to create config directory for {}", path, e);
			return ConfigOperationResult.rejected(lastValidationMessage, activeConfig);
		}

		if (!Files.exists(path)) {
			SpawnVillageConfig defaults = ConfigValidator.sanitizeNormalized(new SpawnVillageConfig());
			activeConfig = defaults;
			writeConfigAndBackup(path, defaults);
			lastValidationPassed = true;
			lastValidationMessage = "Created default config";
			return ConfigOperationResult.ok(lastValidationMessage, activeConfig);
		}

		ConfigOperationResult loaded = loadFromFile(path);
		if (loaded.success()) {
			return loaded;
		}

		// Try restoring from validated backup if main config is corrupt/invalid on boot
		Path backup = getBackupPath();
		if (Files.exists(backup)) {
			ConfigOperationResult backupLoaded = loadFromFile(backup);
			if (backupLoaded.success()) {
				lastValidationMessage = "Recovered from validated backup after invalid config: " + loaded.message();
				SpawnVillageMod.LOGGER.warn("{}", lastValidationMessage);
				return ConfigOperationResult.ok(lastValidationMessage, activeConfig);
			}
		}

		SpawnVillageConfig defaults = ConfigValidator.sanitizeNormalized(new SpawnVillageConfig());
		activeConfig = defaults;
		SpawnVillageMod.LOGGER.warn("Falling back to default config because {} was invalid: {}", path, loaded.message());
		return ConfigOperationResult.rejected(loaded.message(), activeConfig);
	}

	public static synchronized ConfigOperationResult reload() {
		Path path = getConfigPath();
		if (!Files.exists(path)) {
			return loadOrCreate();
		}
		return loadFromFile(path);
	}

	private static ConfigOperationResult loadFromFile(Path path) {
		try {
			String raw = Files.readString(path, StandardCharsets.UTF_8);
			JsonElement rootElement = JsonParser.parseString(raw);
			if (rootElement == null || !rootElement.isJsonObject()) {
				return reject("Config JSON root must be an object.");
			}
			JsonObject jsonObj = rootElement.getAsJsonObject();
			SpawnVillageConfig parsed = GSON.fromJson(jsonObj, SpawnVillageConfig.class);
			if (parsed == null) {
				return reject("Config JSON is empty or null.");
			}

			// Legacy config migration (v0/v1/v2 -> v3):
			// Automatically upgrades the legacy default maxSearchRadiusChunks=20 to 64 on configs with configVersion < 3
			// and fills any newly introduced optional fields without breaking user settings.
			int originalVersion = jsonObj.has("configVersion") ? parsed.configVersion : 0;
			int originalMaxRadius = parsed.maxSearchRadiusChunks;
			boolean migrated = applyLegacyMigrationDefaults(parsed, jsonObj);

			ConfigValidator.ValidationResult validation = ConfigValidator.validate(parsed);
			if (!validation.valid()) {
				return reject(validation.reason());
			}
			SpawnVillageConfig normalized = ConfigValidator.sanitizeNormalized(parsed);
			activeConfig = normalized;
			if (path.equals(getConfigPath())) {
				if (migrated) {
					writeConfigAndBackup(path, normalized);
					SpawnVillageMod.LOGGER.info(
						"Migrated legacy spawnvillage config (v{} -> v{}): maxSearchRadiusChunks {} -> {}, searchTimeoutMs={}, maxStructureCandidatesPerSearch={}.",
						originalVersion,
						normalized.configVersion,
						originalMaxRadius,
						normalized.maxSearchRadiusChunks,
						normalized.searchTimeoutMs,
						normalized.maxStructureCandidatesPerSearch
					);
				} else {
					writeBackupOnly(normalized);
				}
			}
			lastValidationPassed = true;
			lastValidationMessage = migrated
				? "OK (migrated v" + originalVersion + "->v" + normalized.configVersion + ", maxRadius=" + normalized.maxSearchRadiusChunks + ")"
				: "OK";
			return ConfigOperationResult.ok(lastValidationMessage, activeConfig);
		} catch (JsonParseException e) {
			return reject("JSON syntax error: " + e.getMessage());
		} catch (IOException e) {
			return reject("I/O error reading config: " + e.getMessage());
		}
	}

	/**
	 * Safely upgrades older config files (configVersion < 4):
	 * - Upgrades legacy default maxSearchRadiusChunks (20 or 64) to the new default 256 so existing
	 *   auto-generated configs automatically gain the 256-chunk search range.
	 * - Raises legacy MSPT guard defaults (timeout 1500/2500ms -> 5000ms, maxCandidates 64 -> 256) proportionally.
	 * - Preserves deliberate v4+ user choices and custom non-default legacy values.
	 * - Fills newly introduced optional fields with safe defaults.
	 */
	private static boolean applyLegacyMigrationDefaults(SpawnVillageConfig parsed, JsonObject rawJson) {
		boolean migrated = false;
		SpawnVillageConfig defaults = new SpawnVillageConfig();
		int fileVersion = rawJson.has("configVersion") ? parsed.configVersion : 0;

		if (fileVersion < SpawnVillageConfig.CURRENT_CONFIG_VERSION) {
			if (!rawJson.has("maxSearchRadiusChunks")
				|| parsed.maxSearchRadiusChunks == SpawnVillageConfig.LEGACY_V1_DEFAULT_MAX_RADIUS_CHUNKS
				|| parsed.maxSearchRadiusChunks == SpawnVillageConfig.LEGACY_V3_DEFAULT_MAX_RADIUS_CHUNKS) {
				parsed.maxSearchRadiusChunks = defaults.maxSearchRadiusChunks;
			}
			if (!rawJson.has("searchTimeoutMs")
				|| parsed.searchTimeoutMs == 1500
				|| parsed.searchTimeoutMs == 2500) {
				parsed.searchTimeoutMs = defaults.searchTimeoutMs;
			}
			if (!rawJson.has("maxStructureCandidatesPerSearch")
				|| parsed.maxStructureCandidatesPerSearch == 64) {
				parsed.maxStructureCandidatesPerSearch = defaults.maxStructureCandidatesPerSearch;
			}
			parsed.configVersion = SpawnVillageConfig.CURRENT_CONFIG_VERSION;
			migrated = true;
		}
		if (!rawJson.has("searchTimeoutMs")) {
			parsed.searchTimeoutMs = defaults.searchTimeoutMs;
			migrated = true;
		}
		if (!rawJson.has("maxStructureCandidatesPerSearch")) {
			parsed.maxStructureCandidatesPerSearch = defaults.maxStructureCandidatesPerSearch;
			migrated = true;
		}
		if (!rawJson.has("excludedStructurePatterns") && parsed.excludedStructurePatterns == null) {
			parsed.excludedStructurePatterns = defaults.excludedStructurePatterns;
			migrated = true;
		}
		if (!rawJson.has("fallbackMode") && parsed.fallbackMode == null) {
			parsed.fallbackMode = defaults.fallbackMode;
			migrated = true;
		}
		if (!rawJson.has("respawnMode") && parsed.respawnMode == null) {
			parsed.respawnMode = defaults.respawnMode;
			migrated = true;
		}
		return migrated;
	}

	private static ConfigOperationResult reject(String reason) {
		lastValidationPassed = false;
		lastValidationMessage = reason;
		rejectedOperationCount++;
		SpawnVillageMod.LOGGER.warn("Rejected spawnvillage config change: {}", reason);
		return ConfigOperationResult.rejected(reason, activeConfig);
	}

	private static void writeConfigAndBackup(Path path, SpawnVillageConfig config) {
		try {
			String json = GSON.toJson(config) + "\n";
			Path temp = path.resolveSibling(path.getFileName().toString() + ".tmp");
			Files.writeString(temp, json, StandardCharsets.UTF_8);
			Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			writeBackupOnly(config);
		} catch (IOException e) {
			try {
				String json = GSON.toJson(config) + "\n";
				Files.writeString(path, json, StandardCharsets.UTF_8);
				writeBackupOnly(config);
			} catch (IOException ex) {
				SpawnVillageMod.LOGGER.error("Failed to write config file {}", path, ex);
			}
		}
	}

	private static void writeBackupOnly(SpawnVillageConfig config) {
		Path backup = getBackupPath();
		try {
			if (backup.getParent() != null) {
				Files.createDirectories(backup.getParent());
			}
			String json = GSON.toJson(config) + "\n";
			Files.writeString(backup, json, StandardCharsets.UTF_8);
		} catch (IOException e) {
			SpawnVillageMod.LOGGER.warn("Failed to update validated backup {}: {}", backup, e.getMessage());
		}
	}
}
