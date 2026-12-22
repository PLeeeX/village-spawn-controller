package com.spawnvillage;

import com.spawnvillage.config.SpawnVillageConfig;
import com.spawnvillage.config.SpawnVillageConfigManager;
import net.fabricmc.api.DedicatedServerModInitializer;

/**
 * Dedicated server entrypoint (contains zero client references).
 */
public final class SpawnVillageServerMod implements DedicatedServerModInitializer {
	@Override
	public void onInitializeServer() {
		SpawnVillageConfig cfg = SpawnVillageConfigManager.get();
		SpawnVillageMod.LOGGER.info(
			"Village Spawn & Respawn Controller dedicated server ready (radii={}->{}..{} step={}, tag={}, excludeAbandoned={}, mode={}, minVillagers={}, minBeds={}).",
			cfg.initialSearchRadiusChunks,
			cfg.secondSearchRadiusChunks,
			cfg.maxSearchRadiusChunks,
			cfg.searchRadiusStepChunks,
			cfg.targetVillageTag,
			cfg.excludeAbandonedVillages,
			cfg.respawnMode,
			cfg.minSurvivingVillagers,
			cfg.minSurvivingBeds
		);
	}
}
