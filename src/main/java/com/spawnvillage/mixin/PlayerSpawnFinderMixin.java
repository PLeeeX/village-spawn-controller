package com.spawnvillage.mixin;

import com.spawnvillage.core.VillageSpawnController;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.PlayerSpawnFinder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/**
 * Hooks PlayerSpawnFinder.findSpawn BEFORE PrepareSpawnTask loads player chunks,
 * guaranteeing that brand-new players land directly at the verified open-sky safe village coordinate
 * without random respawn-radius scatter onto roofs or post-spawn teleports.
 */
@Mixin(PlayerSpawnFinder.class)
public abstract class PlayerSpawnFinderMixin {
	@Inject(method = "findSpawn", at = @At("HEAD"), cancellable = true)
	private static void spawnvillage$resolvePreChunkLoadVillageSpawn(
		ServerLevel level,
		BlockPos spawnSuggestion,
		CallbackInfoReturnable<CompletableFuture<Vec3>> cir
	) {
		Optional<Vec3> resolved = VillageSpawnController.tryResolvePreChunkLoadSpawn(level, spawnSuggestion);
		if (resolved.isPresent()) {
			cir.setReturnValue(CompletableFuture.completedFuture(resolved.get()));
		}
	}
}
