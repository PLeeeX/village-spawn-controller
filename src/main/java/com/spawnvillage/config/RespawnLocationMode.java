package com.spawnvillage.config;

/**
 * Policy for handling temporary respawn coordinates when a player's bed/anchor is unset or reset.
 */
public enum RespawnLocationMode {
	RECORD_TEMPORARY("command.spawnvillage.mode.record_temporary", "RECORD_TEMPORARY"),
	ALWAYS_RESEARCH("command.spawnvillage.mode.always_research", "ALWAYS_RESEARCH");

	private final String translationKey;
	private final String fallbackText;

	RespawnLocationMode(String translationKey, String fallbackText) {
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
