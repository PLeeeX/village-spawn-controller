package com.spawnvillage.command;

import com.mojang.brigadier.CommandDispatcher;
import com.spawnvillage.SpawnVillageMod;
import com.spawnvillage.config.ConfigOperationResult;
import com.spawnvillage.config.SpawnVillageConfig;
import com.spawnvillage.config.SpawnVillageConfigManager;
import com.spawnvillage.core.PlayerSpawnState;
import com.spawnvillage.core.SpawnDiagnosticRecord;
import com.spawnvillage.core.VillageLocatorService;
import com.spawnvillage.core.VillageSpawnController;
import com.spawnvillage.core.VillageSpawnSavedData;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.PermissionCheck;
import net.minecraft.server.permissions.PermissionSet;
import net.minecraft.server.permissions.Permissions;

import java.util.Locale;
import java.util.UUID;

/**
 * Registers OP-only Brigadier commands under the independent /spawnvillage namespace:
 * - /spawnvillage debug status
 * - /spawnvillage config reload
 */
public final class SpawnVillageCommands {
	private SpawnVillageCommands() {
	}

	public static void register() {
		CommandRegistrationCallback.EVENT.register(SpawnVillageCommands::registerCommands);
	}

	public static boolean hasOperatorPermission(CommandSourceStack source) {
		return source != null && hasOperatorPermission(source.permissions());
	}

	public static boolean hasOperatorPermission(PermissionSet permissions) {
		return permissions != null && permissions.hasPermission(Permissions.COMMANDS_GAMEMASTER);
	}

	/**
	 * Registers /spawnvillage command nodes onto the given Brigadier dispatcher.
	 * Uses vanilla Commands.hasPermission(new PermissionCheck.Require(Permissions.COMMANDS_GAMEMASTER))
	 * constructed lazily during command registration (after Minecraft Bootstrap) so both MC 26.3
	 * and MC 26.4.1+ CommandBox.convertNodePermissionCheck accept the predicate.
	 */
	public static void registerCommands(
		CommandDispatcher<CommandSourceStack> dispatcher,
		CommandBuildContext registryAccess,
		Commands.CommandSelection environment
	) {
		if (dispatcher == null) {
			return;
		}
		dispatcher.register(
			Commands.literal("spawnvillage")
				.requires(Commands.hasPermission(new PermissionCheck.Require(Permissions.COMMANDS_GAMEMASTER)))
				.then(Commands.literal("debug")
					.then(Commands.literal("status")
						.executes(ctx -> executeDebugStatus(ctx.getSource(), ctx.getSource().getPlayer()))))
				.then(Commands.literal("config")
					.then(Commands.literal("reload")
						.executes(ctx -> executeConfigReload(ctx.getSource()))))
		);
		SpawnVillageMod.LOGGER.info(
			"Registered OP-only /spawnvillage commands (debug status, config reload; environment={}).",
			environment
		);
	}

	private static int executeConfigReload(CommandSourceStack source) {
		ConfigOperationResult result = SpawnVillageConfigManager.reload();
		if (!result.success()) {
			source.sendFailure(Component.translatableWithFallback(
				"command.spawnvillage.reload_failed",
				"[SpawnVillage] Reload rejected (previous config retained): %s",
				result.message()
			));
			return 0;
		}
		// Invalidate abandoned-village chunk cache in case targetVillageTag or excludedStructurePatterns changed
		VillageLocatorService.clearAbandonedCache();
		SpawnVillageConfig cfg = result.activeConfig();
		source.sendSuccess(
			() -> Component.translatableWithFallback(
				"command.spawnvillage.reloaded",
				"[SpawnVillage] Reloaded %s (radii=%s->%s..%s chunks, mode=%s).",
				SpawnVillageConfigManager.getConfigPath().toString(),
				cfg.initialSearchRadiusChunks,
				cfg.secondSearchRadiusChunks,
				cfg.maxSearchRadiusChunks,
				Component.translatableWithFallback(cfg.respawnMode.translationKey(), cfg.respawnMode.fallbackText())
			),
			true
		);
		return 1;
	}

	private static int executeDebugStatus(CommandSourceStack source, ServerPlayer targetPlayer) {
		SpawnVillageConfig cfg = SpawnVillageConfigManager.get();
		UUID playerId = targetPlayer != null ? targetPlayer.getUUID() : null;
		SpawnDiagnosticRecord diag = VillageSpawnController.getDiagnosticForPlayer(playerId);

		VillageSpawnSavedData savedData = VillageSpawnSavedData.get(source.getServer());
		PlayerSpawnState persisted = (savedData != null && playerId != null) ? savedData.getPlayerState(playerId) : null;
		SpawnVillageConfigManager.DiagnosticState cfgDiag = SpawnVillageConfigManager.getDiagnosticState();

		String targetName = targetPlayer != null ? targetPlayer.getPlainTextName() : "World";
		source.sendSuccess(() -> Component.translatableWithFallback(
			"command.spawnvillage.debug.header",
			"=== Village Spawn & Respawn Status (%s) ===",
			targetName
		), false);

		// 1. Active Config Summary
		source.sendSuccess(() -> Component.translatableWithFallback(
			"command.spawnvillage.debug.config",
			"Config: radii=%s->%s (step=%s, max=%s) | guard=%sms/%s cands | tag=%s | excludeAbandoned=%s | mode=%s | minVillagers=%s, minBeds=%s",
			cfg.initialSearchRadiusChunks,
			cfg.secondSearchRadiusChunks,
			cfg.searchRadiusStepChunks,
			cfg.maxSearchRadiusChunks,
			cfg.searchTimeoutMs,
			cfg.maxStructureCandidatesPerSearch,
			cfg.targetVillageTag,
			yesNo(cfg.excludeAbandonedVillages),
			Component.translatableWithFallback(cfg.respawnMode.translationKey(), cfg.respawnMode.fallbackText()),
			cfg.minSurvivingVillagers,
			cfg.minSurvivingBeds
		), false);

		// 2. Last Death Coordinates & Dimension
		BlockPos deathPos = diag.lastDeathPos() != null
			? diag.lastDeathPos()
			: (persisted != null && persisted.getLastDeathPos() != null ? persisted.getLastDeathPos().pos() : null);
		String deathDim = diag.lastDeathDimension() != null
			? diag.lastDeathDimension().toString()
			: (persisted != null && persisted.getLastDeathPos() != null
				? persisted.getLastDeathPos().dimension().identifier().toString()
				: "N/A");
		if (deathPos != null) {
			source.sendSuccess(() -> Component.translatableWithFallback(
				"command.spawnvillage.debug.death",
				"Last Death: (%s) in %s",
				formatPos(deathPos),
				deathDim
			), false);
		} else {
			source.sendSuccess(() -> Component.translatableWithFallback(
				"command.spawnvillage.debug.death_none",
				"Last Death: None recorded"
			), false);
		}

		// 3. Reset Reason & Temporary Respawn Position
		BlockPos activeTemp = diag.activeTemporaryRespawnPos() != null
			? diag.activeTemporaryRespawnPos()
			: (persisted != null ? persisted.getTemporaryRespawnPos() : null);
		source.sendSuccess(() -> Component.translatableWithFallback(
			"command.spawnvillage.debug.reset_reason",
			"Reset Reason: %s | Temp Respawn: (%s) | Overwritten: %s",
			Component.translatableWithFallback(diag.resetReason().translationKey(), diag.resetReason().fallbackText()),
			activeTemp != null ? formatPos(activeTemp) : "N/A",
			yesNo(diag.temporaryRespawnOverwritten())
		), false);

		// 4. Search Origin, Applied Max Radius, Target Tag & Village Result
		int maxRadiusShown = diag.configuredMaxRadiusChunks() > 0 ? diag.configuredMaxRadiusChunks() : cfg.maxSearchRadiusChunks;
		source.sendSuccess(() -> Component.translatableWithFallback(
			"command.spawnvillage.debug.search_context",
			"Search Origin: (%s) | Applied Max Radius: %s chunks | Target Tag: %s | Stop: %s | Elapsed: %sms",
			diag.searchOrigin() != null ? formatPos(diag.searchOrigin()) : "N/A",
			maxRadiusShown,
			cfg.targetVillageTag,
			Component.translatableWithFallback(diag.searchStopReason().translationKey(), diag.searchStopReason().fallbackText()),
			diag.searchElapsedMs()
		), false);

		if (diag.villageFound() && diag.villagePos() != null) {
			source.sendSuccess(() -> Component.translatableWithFallback(
				"command.spawnvillage.debug.village_found",
				"Village: (%s) | Distance: %s blocks (%s chunks) | Reached Radius: %s/%s chunks | Abandoned Skipped: %s | Time: %sms",
				formatPos(diag.villagePos()),
				formatFixed(diag.villageDistanceBlocks(), 1),
				formatFixed(diag.villageDistanceChunks(), 2),
				diag.usedSearchRadiusChunks(),
				maxRadiusShown,
				diag.abandonedVillagesSkipped(),
				diag.searchElapsedMs()
			), false);
		} else {
			source.sendSuccess(() -> Component.translatableWithFallback(
				"command.spawnvillage.debug.village_not_found",
				"Village: Not found | Reached Radius: %s/%s chunks | Stop: %s | Abandoned Skipped: %s | Checked: %s (%sms)",
				diag.usedSearchRadiusChunks(),
				maxRadiusShown,
				Component.translatableWithFallback(diag.searchStopReason().translationKey(), diag.searchStopReason().fallbackText()),
				diag.abandonedVillagesSkipped(),
				diag.evaluatedCandidates(),
				diag.searchElapsedMs()
			), false);
		}

		// 5. Survival Check Results (Structure, Villagers, Beds)
		if (diag.survivalCheckRan()) {
			source.sendSuccess(() -> Component.translatableWithFallback(
				"command.spawnvillage.debug.survival",
				"Survival Check: Passed=%s | Structure=%s | Villagers=%s/%s | Beds=%s/%s",
				yesNo(diag.survivalPassed()),
				yesNo(diag.survivalStructurePresent()),
				diag.survivalVillagerCount(),
				cfg.minSurvivingVillagers,
				diag.survivalBedCount(),
				cfg.minSurvivingBeds
			), false);
		} else {
			source.sendSuccess(() -> Component.translatableWithFallback(
				"command.spawnvillage.debug.survival_not_run",
				"Survival Check: Not executed for last event"
			), false);
		}

		// 6. Landing Safety (Solid Ground, Air Volume, Open Sky) & Fallback Status
		source.sendSuccess(() -> Component.translatableWithFallback(
			"command.spawnvillage.debug.landing_fallback",
			"Landing: (%s) [solid=%s, air=%s, sky=%s] | Fallback: %s (%s)",
			diag.resolvedSpawnPos() != null ? formatPos(diag.resolvedSpawnPos()) : "N/A",
			yesNo(diag.landingSafeSolidGround()),
			yesNo(diag.landingSafeAirVolume()),
			yesNo(diag.landingSkyVisible()),
			yesNo(diag.fallbackUsed()),
			diag.fallbackDetail()
		), false);

		// 7. Config validation & backup health
		source.sendSuccess(() -> Component.translatableWithFallback(
			"command.spawnvillage.debug.config_health",
			"Config State: %s | Backup Exists: %s | Rejected Ops: %s",
			cfgDiag.lastValidationPassed()
				? Component.translatableWithFallback("command.spawnvillage.valid", "VALID")
				: Component.translatableWithFallback("command.spawnvillage.rejected", "REJECTED"),
			yesNo(cfgDiag.backupFileExists()),
			cfgDiag.rejectedOperationCount()
		), false);

		return 1;
	}

	private static String formatPos(BlockPos pos) {
		return pos.getX() + ", " + pos.getY() + ", " + pos.getZ();
	}

	private static Component yesNo(boolean value) {
		return value
			? Component.translatableWithFallback("command.spawnvillage.yes", "YES")
			: Component.translatableWithFallback("command.spawnvillage.no", "NO");
	}

	private static String formatFixed(double value, int decimals) {
		if (!Double.isFinite(value)) {
			return Double.toString(value);
		}
		return String.format(Locale.ROOT, "%." + decimals + "f", value);
	}
}
