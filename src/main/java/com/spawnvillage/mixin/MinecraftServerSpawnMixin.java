package com.spawnvillage.mixin;

import com.spawnvillage.core.VillageSpawnController;
import net.minecraft.SharedConstants;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.progress.LevelLoadListener;
import net.minecraft.world.level.storage.ServerLevelData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Hooks MinecraftServer.setInitialSpawn BEFORE initial world spawn chunks are loaded
 * so the world's spawn coordinate is placed directly in the nearest living Overworld village.
 */
@Mixin(MinecraftServer.class)
public abstract class MinecraftServerSpawnMixin {
	@Inject(method = "setInitialSpawn", at = @At("HEAD"), cancellable = true)
	private static void spawnvillage$resolveInitialVillageSpawn(
		ServerLevel level,
		ServerLevelData levelData,
		boolean generateBonusChest,
		boolean isDebug,
		LevelLoadListener loadListener,
		CallbackInfo ci
	) {
		if (isDebug) {
			return;
		}
		if (SharedConstants.DEBUG_ONLY_GENERATE_HALF_THE_WORLD && SharedConstants.DEBUG_WORLD_RECREATE) {
			return;
		}
		if (VillageSpawnController.tryResolveInitialWorldSpawn(level, levelData, generateBonusChest, loadListener)) {
			ci.cancel();
		}
	}
}
