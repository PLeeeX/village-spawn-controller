package com.spawnvillage.client;

import com.spawnvillage.SpawnVillageMod;
import net.fabricmc.api.ClientModInitializer;

/**
 * Isolated client entrypoint (in src/client source set).
 * All village search, safe landing, temporary respawn survival checks, and respawn resolution run on the Logical Server.
 */
public final class SpawnVillageClientMod implements ClientModInitializer {
	@Override
	public void onInitializeClient() {
		SpawnVillageMod.LOGGER.info("Village Spawn & Respawn Controller client entrypoint initialized (server-authoritative mode).");
	}
}
