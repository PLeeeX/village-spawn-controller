package com.spawnvillage.mixin;

import com.spawnvillage.core.VillageSpawnController;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.level.portal.TeleportTransition;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Server-side player hooks:
 * 1. Records death coordinates & dimension on die()
 * 2. Remembers Overworld bed/forced respawn coordinates on setRespawnPosition() for cross-dimension priority
 * 3. Intercepts unset / broken respawn resolution BEFORE world-spawn chunks are loaded in findRespawnPositionAndUseSpawnBlock()
 */
@Mixin(ServerPlayer.class)
public abstract class ServerPlayerRespawnMixin {
	@Unique
	private boolean spawnvillage$currentUseSpawnBlock = false;

	@Unique
	private boolean spawnvillage$handledResetRespawn = false;

	@Inject(method = "die", at = @At("HEAD"))
	private void spawnvillage$onPlayerDie(DamageSource damageSource, CallbackInfo ci) {
		VillageSpawnController.onPlayerDeath((ServerPlayer) (Object) this);
	}

	@Inject(method = "setRespawnPosition", at = @At("TAIL"))
	private void spawnvillage$onSetRespawnPosition(ServerPlayer.RespawnConfig respawnConfig, boolean sendMessage, CallbackInfo ci) {
		VillageSpawnController.onSetRespawnPosition((ServerPlayer) (Object) this, respawnConfig);
	}

	@Inject(method = "findRespawnPositionAndUseSpawnBlock", at = @At("HEAD"))
	private void spawnvillage$captureUseSpawnBlock(
		boolean useSpawnBlock,
		TeleportTransition.PostTeleportTransition postTeleportTransition,
		CallbackInfoReturnable<TeleportTransition> cir
	) {
		this.spawnvillage$currentUseSpawnBlock = useSpawnBlock;
		this.spawnvillage$handledResetRespawn = false;
	}

	@Redirect(
		method = "findRespawnPositionAndUseSpawnBlock",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/world/level/portal/TeleportTransition;missingRespawnBlock(Lnet/minecraft/server/level/ServerPlayer;Lnet/minecraft/world/level/portal/TeleportTransition$PostTeleportTransition;)Lnet/minecraft/world/level/portal/TeleportTransition;"
		)
	)
	private TeleportTransition spawnvillage$redirectMissingRespawnBlock(
		ServerPlayer targetPlayer,
		TeleportTransition.PostTeleportTransition postTeleportTransition
	) {
		this.spawnvillage$handledResetRespawn = true;
		return VillageSpawnController.resolveResetRespawnOrVanilla(
			targetPlayer,
			this.spawnvillage$currentUseSpawnBlock,
			true,
			postTeleportTransition
		);
	}

	@Redirect(
		method = "findRespawnPositionAndUseSpawnBlock",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/world/level/portal/TeleportTransition;createDefault(Lnet/minecraft/server/level/ServerPlayer;Lnet/minecraft/world/level/portal/TeleportTransition$PostTeleportTransition;)Lnet/minecraft/world/level/portal/TeleportTransition;"
		)
	)
	private TeleportTransition spawnvillage$redirectCreateDefaultRespawn(
		ServerPlayer targetPlayer,
		TeleportTransition.PostTeleportTransition postTeleportTransition
	) {
		this.spawnvillage$handledResetRespawn = true;
		return VillageSpawnController.resolveResetRespawnOrVanilla(
			targetPlayer,
			this.spawnvillage$currentUseSpawnBlock,
			false,
			postTeleportTransition
		);
	}

	@Inject(method = "findRespawnPositionAndUseSpawnBlock", at = @At("RETURN"))
	private void spawnvillage$recordValidVanillaRespawn(
		boolean useSpawnBlock,
		TeleportTransition.PostTeleportTransition postTeleportTransition,
		CallbackInfoReturnable<TeleportTransition> cir
	) {
		try {
			if (!this.spawnvillage$handledResetRespawn) {
				VillageSpawnController.recordValidVanillaRespawn((ServerPlayer) (Object) this, useSpawnBlock, cir.getReturnValue());
			}
		} finally {
			this.spawnvillage$currentUseSpawnBlock = false;
			this.spawnvillage$handledResetRespawn = false;
		}
	}
}
