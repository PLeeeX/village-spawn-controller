package com.spawnvillage;

import com.spawnvillage.command.SpawnVillageCommands;
import com.spawnvillage.config.SpawnVillageConfigManager;
import com.spawnvillage.event.SpawnVillageEvents;
import net.fabricmc.api.ModInitializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Common (main) entrypoint for Village Spawn & Respawn Controller.
 * Strictly deterministic initialization order:
 * 1. Load & validate JSON config and ensure validated backup
 * 2. Register logical-server lifecycle & player tracking events
 * 3. Register OP-only Brigadier commands (/spawnvillage debug status, /spawnvillage config reload)
 */
public final class SpawnVillageMod implements ModInitializer {
	public static final String MOD_ID = "spawnvillage";
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	@Override
	public void onInitialize() {
		// 1. Config, validation, and backup initialization
		SpawnVillageConfigManager.loadOrCreate();

		// 2. Logical-server lifecycle & player state events
		SpawnVillageEvents.register();

		// 3. OP-only Brigadier commands
		SpawnVillageCommands.register();

		var cfg = SpawnVillageConfigManager.get();
		LOGGER.info(
			"Village Spawn & Respawn Controller initialized (configVersion={}, radii={}->{}..{} step={}, appliedMaxRadius={}, tag={}, excludeAbandoned={}, timeout={}ms, maxCandidates={}, mode={}).",
			cfg.configVersion,
			cfg.initialSearchRadiusChunks,
			cfg.secondSearchRadiusChunks,
			cfg.maxSearchRadiusChunks,
			cfg.searchRadiusStepChunks,
			cfg.maxSearchRadiusChunks,
			cfg.targetVillageTag,
			cfg.excludeAbandonedVillages,
			cfg.searchTimeoutMs,
			cfg.maxStructureCandidatesPerSearch,
			cfg.respawnMode
		);
	}
}
