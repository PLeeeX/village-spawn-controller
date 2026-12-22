package com.spawnvillage.config;

import java.util.ArrayList;
import java.util.List;

/**
 * Persistent JSON configuration for Village Spawn & Respawn Controller (config/spawnvillage.json).
 */
public final class SpawnVillageConfig {
	public static final int CURRENT_CONFIG_VERSION = 4;
	public static final int LEGACY_V1_DEFAULT_MAX_RADIUS_CHUNKS = 20;
	public static final int LEGACY_V3_DEFAULT_MAX_RADIUS_CHUNKS = 64;

	// Staged village search radii in chunks (default: 12 -> 16 -> 17 -> ... -> 256)
	public int configVersion = CURRENT_CONFIG_VERSION;
	public int initialSearchRadiusChunks = 12;
	public int secondSearchRadiusChunks = 16;
	public int searchRadiusStepChunks = 1;
	public int maxSearchRadiusChunks = 256;

	// MSPT spike protection for wide-radius (up to 256+ chunk) village searches
	public int searchTimeoutMs = 5000;
	public int maxStructureCandidatesPerSearch = 256;

	// Target structure tag and abandoned/zombie village exclusion
	public String targetVillageTag = "minecraft:village";
	public boolean excludeAbandonedVillages = true;
	public List<String> excludedStructurePatterns = new ArrayList<>(List.of("zombie", "abandoned"));

	// Fallback behavior when no valid village / safe landing spot is found
	public FallbackMode fallbackMode = FallbackMode.VANILLA_WORLD_SPAWN;

	// Safe landing Y-correction and search radius (solid ground + air volume + open sky)
	public boolean safeYCorrectionEnabled = true;
	public int safeLandingSearchRadiusBlocks = 24;

	// Respawn mode: RECORD_TEMPORARY (default) or ALWAYS_RESEARCH
	public RespawnLocationMode respawnMode = RespawnLocationMode.RECORD_TEMPORARY;

	// Temporary respawn survival thresholds (default: >= 2 villagers and >= 2 beds)
	public int minSurvivingVillagers = 2;
	public int minSurvivingBeds = 2;
	public int survivalCheckSearchPaddingBlocks = 16;

	public SpawnVillageConfig() {
	}

	public SpawnVillageConfig copy() {
		SpawnVillageConfig copy = new SpawnVillageConfig();
		copy.configVersion = this.configVersion;
		copy.initialSearchRadiusChunks = this.initialSearchRadiusChunks;
		copy.secondSearchRadiusChunks = this.secondSearchRadiusChunks;
		copy.searchRadiusStepChunks = this.searchRadiusStepChunks;
		copy.maxSearchRadiusChunks = this.maxSearchRadiusChunks;
		copy.searchTimeoutMs = this.searchTimeoutMs;
		copy.maxStructureCandidatesPerSearch = this.maxStructureCandidatesPerSearch;
		copy.targetVillageTag = this.targetVillageTag;
		copy.excludeAbandonedVillages = this.excludeAbandonedVillages;
		copy.excludedStructurePatterns = this.excludedStructurePatterns == null
			? new ArrayList<>()
			: new ArrayList<>(this.excludedStructurePatterns);
		copy.fallbackMode = this.fallbackMode;
		copy.safeYCorrectionEnabled = this.safeYCorrectionEnabled;
		copy.safeLandingSearchRadiusBlocks = this.safeLandingSearchRadiusBlocks;
		copy.respawnMode = this.respawnMode;
		copy.minSurvivingVillagers = this.minSurvivingVillagers;
		copy.minSurvivingBeds = this.minSurvivingBeds;
		copy.survivalCheckSearchPaddingBlocks = this.survivalCheckSearchPaddingBlocks;
		return copy;
	}
}
