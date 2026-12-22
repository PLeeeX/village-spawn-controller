package com.spawnvillage.config;

/**
 * Result of a config load, reload, or save operation.
 */
public record ConfigOperationResult(boolean success, String message, SpawnVillageConfig activeConfig) {
	public static ConfigOperationResult ok(String message, SpawnVillageConfig activeConfig) {
		return new ConfigOperationResult(true, message, activeConfig);
	}

	public static ConfigOperationResult rejected(String message, SpawnVillageConfig activeConfig) {
		return new ConfigOperationResult(false, message, activeConfig);
	}
}
