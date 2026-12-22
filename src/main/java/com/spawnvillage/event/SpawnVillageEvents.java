package com.spawnvillage.event;

import com.spawnvillage.core.VillageSpawnController;
import net.fabricmc.fabric.api.entity.event.v1.ServerEntityLevelChangeEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;

/**
 * Registers logical-server lifecycle and player tracking events.
 */
public final class SpawnVillageEvents {
	private SpawnVillageEvents() {
	}

	public static void register() {
		// Clear stale diagnostics BEFORE level load / setInitialSpawn (not on SERVER_STARTED, which fires AFTER setInitialSpawn)
		ServerLifecycleEvents.SERVER_STARTING.register(server -> VillageSpawnController.clearRuntimeDiagnostics());
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> VillageSpawnController.clearRuntimeDiagnostics());

		ServerPlayConnectionEvents.JOIN.register((handler, sender, server) ->
			VillageSpawnController.onPlayerJoined(handler.getPlayer())
		);

		ServerEntityLevelChangeEvents.AFTER_PLAYER_CHANGE_LEVEL.register((player, origin, destination) ->
			VillageSpawnController.onPlayerChangedDimension(player, origin, destination)
		);
	}
}
