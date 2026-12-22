package com.spawnvillage.config;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Pure validation helper for SpawnVillageConfig.
 */
public final class ConfigValidator {
	public static final int MIN_RADIUS_CHUNKS = 1;
	public static final int MAX_RADIUS_CHUNKS = 512;
	public static final int MIN_SEARCH_TIMEOUT_MS = 100;
	public static final int MAX_SEARCH_TIMEOUT_MS = 60000;
	public static final int MIN_STRUCTURE_CANDIDATES = 4;
	public static final int MAX_STRUCTURE_CANDIDATES = 1024;
	public static final int MIN_SAFE_LANDING_RADIUS = 0;
	public static final int MAX_SAFE_LANDING_RADIUS = 64;
	public static final int MAX_SURVIVAL_THRESHOLD = 100;
	public static final int MAX_SURVIVAL_PADDING = 64;

	private static final Pattern IDENTIFIER_PATTERN = Pattern.compile("^[a-z0-9_.-]+:[a-z0-9/._-]+$");

	private ConfigValidator() {
	}

	public record ValidationResult(boolean valid, String reason) {
		public static ValidationResult ok() {
			return new ValidationResult(true, "OK");
		}

		public static ValidationResult fail(String reason) {
			return new ValidationResult(false, reason);
		}
	}

	public static ValidationResult validate(SpawnVillageConfig cfg) {
		if (cfg == null) {
			return ValidationResult.fail("Configuration object is null.");
		}
		if (cfg.initialSearchRadiusChunks < MIN_RADIUS_CHUNKS || cfg.initialSearchRadiusChunks > MAX_RADIUS_CHUNKS) {
			return ValidationResult.fail("initialSearchRadiusChunks must be between " + MIN_RADIUS_CHUNKS + " and " + MAX_RADIUS_CHUNKS + ".");
		}
		if (cfg.secondSearchRadiusChunks < cfg.initialSearchRadiusChunks || cfg.secondSearchRadiusChunks > MAX_RADIUS_CHUNKS) {
			return ValidationResult.fail("secondSearchRadiusChunks must be >= initialSearchRadiusChunks and <= " + MAX_RADIUS_CHUNKS + ".");
		}
		if (cfg.searchRadiusStepChunks < 1 || cfg.searchRadiusStepChunks > MAX_RADIUS_CHUNKS) {
			return ValidationResult.fail("searchRadiusStepChunks must be between 1 and " + MAX_RADIUS_CHUNKS + ".");
		}
		if (cfg.maxSearchRadiusChunks < cfg.secondSearchRadiusChunks || cfg.maxSearchRadiusChunks > MAX_RADIUS_CHUNKS) {
			return ValidationResult.fail("maxSearchRadiusChunks must be >= secondSearchRadiusChunks and <= " + MAX_RADIUS_CHUNKS + ".");
		}
		if (cfg.searchTimeoutMs < MIN_SEARCH_TIMEOUT_MS || cfg.searchTimeoutMs > MAX_SEARCH_TIMEOUT_MS) {
			return ValidationResult.fail("searchTimeoutMs must be between " + MIN_SEARCH_TIMEOUT_MS + " and " + MAX_SEARCH_TIMEOUT_MS + ".");
		}
		if (cfg.maxStructureCandidatesPerSearch < MIN_STRUCTURE_CANDIDATES || cfg.maxStructureCandidatesPerSearch > MAX_STRUCTURE_CANDIDATES) {
			return ValidationResult.fail("maxStructureCandidatesPerSearch must be between " + MIN_STRUCTURE_CANDIDATES + " and " + MAX_STRUCTURE_CANDIDATES + ".");
		}
		if (cfg.targetVillageTag == null || cfg.targetVillageTag.isBlank()) {
			return ValidationResult.fail("targetVillageTag must not be blank.");
		}
		String normalizedTag = normalizeTagId(cfg.targetVillageTag);
		if (!IDENTIFIER_PATTERN.matcher(normalizedTag).matches()) {
			return ValidationResult.fail("targetVillageTag is not a valid resource identifier: " + cfg.targetVillageTag);
		}
		if (cfg.excludedStructurePatterns == null) {
			return ValidationResult.fail("excludedStructurePatterns must not be null.");
		}
		for (String pattern : cfg.excludedStructurePatterns) {
			if (pattern == null || pattern.isBlank()) {
				return ValidationResult.fail("excludedStructurePatterns must not contain null or blank entries.");
			}
		}
		if (cfg.fallbackMode == null) {
			return ValidationResult.fail("fallbackMode must be VANILLA_WORLD_SPAWN or NEAREST_SAFE_GROUND.");
		}
		if (cfg.safeLandingSearchRadiusBlocks < MIN_SAFE_LANDING_RADIUS || cfg.safeLandingSearchRadiusBlocks > MAX_SAFE_LANDING_RADIUS) {
			return ValidationResult.fail("safeLandingSearchRadiusBlocks must be between " + MIN_SAFE_LANDING_RADIUS + " and " + MAX_SAFE_LANDING_RADIUS + ".");
		}
		if (cfg.respawnMode == null) {
			return ValidationResult.fail("respawnMode must be RECORD_TEMPORARY or ALWAYS_RESEARCH.");
		}
		if (cfg.minSurvivingVillagers < 0 || cfg.minSurvivingVillagers > MAX_SURVIVAL_THRESHOLD) {
			return ValidationResult.fail("minSurvivingVillagers must be between 0 and " + MAX_SURVIVAL_THRESHOLD + ".");
		}
		if (cfg.minSurvivingBeds < 0 || cfg.minSurvivingBeds > MAX_SURVIVAL_THRESHOLD) {
			return ValidationResult.fail("minSurvivingBeds must be between 0 and " + MAX_SURVIVAL_THRESHOLD + ".");
		}
		if (cfg.survivalCheckSearchPaddingBlocks < 0 || cfg.survivalCheckSearchPaddingBlocks > MAX_SURVIVAL_PADDING) {
			return ValidationResult.fail("survivalCheckSearchPaddingBlocks must be between 0 and " + MAX_SURVIVAL_PADDING + ".");
		}
		return ValidationResult.ok();
	}

	/**
	 * Strips optional leading '#' and normalizes default minecraft namespace.
	 */
	public static String normalizeTagId(String rawTag) {
		if (rawTag == null) {
			return "";
		}
		String trimmed = rawTag.trim();
		if (trimmed.startsWith("#")) {
			trimmed = trimmed.substring(1).trim();
		}
		if (!trimmed.contains(":") && !trimmed.isEmpty()) {
			trimmed = "minecraft:" + trimmed;
		}
		return trimmed.toLowerCase(Locale.ROOT);
	}

	/**
	 * Normalizes mutable fields on a validated config (e.g. trims tag ID and patterns).
	 */
	public static SpawnVillageConfig sanitizeNormalized(SpawnVillageConfig cfg) {
		SpawnVillageConfig copy = cfg.copy();
		copy.targetVillageTag = normalizeTagId(copy.targetVillageTag);
		List<String> cleanPatterns = new ArrayList<>();
		for (String p : copy.excludedStructurePatterns) {
			cleanPatterns.add(p.trim().toLowerCase(Locale.ROOT));
		}
		copy.excludedStructurePatterns = cleanPatterns;
		return copy;
	}
}
