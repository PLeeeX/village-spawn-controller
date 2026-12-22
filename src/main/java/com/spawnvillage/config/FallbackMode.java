package com.spawnvillage.config;

/**
 * Fallback strategy when no living village (or safe landing coordinate inside one) is found within maxSearchRadiusChunks.
 */
public enum FallbackMode {
	VANILLA_WORLD_SPAWN("command.spawnvillage.fallback.vanilla_world_spawn", "VANILLA_WORLD_SPAWN"),
	NEAREST_SAFE_GROUND("command.spawnvillage.fallback.nearest_safe_ground", "NEAREST_SAFE_GROUND");

	private final String translationKey;
	private final String fallbackText;

	FallbackMode(String translationKey, String fallbackText) {
		this.translationKey = translationKey;
		this.fallbackText = fallbackText;
	}

	public String translationKey() {
		return translationKey;
	}

	public String fallbackText() {
		return fallbackText;
	}
}
