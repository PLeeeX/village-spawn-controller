package com.spawnvillage.core;

import com.spawnvillage.SpawnVillageMod;
import com.spawnvillage.config.FallbackMode;
import com.spawnvillage.config.RespawnLocationMode;
import com.spawnvillage.config.SpawnVillageConfig;
import com.spawnvillage.config.SpawnVillageConfigManager;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.worldgen.features.MiscOverworldFeatures;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.progress.LevelLoadListener;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.AbstractBedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RespawnAnchorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.level.storage.LevelData;
import net.minecraft.world.level.storage.ServerLevelData;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Central Logical-Server controller for pre-chunk-load initial village spawns,
 * death tracking, temporary respawn survival verification, cross-dimension priority,
 * and diagnostic status recording.
 */
public final class VillageSpawnController {
	private static final Map<UUID, SpawnDiagnosticRecord> PLAYER_DIAGNOSTICS = new ConcurrentHashMap<>();
	private static volatile SpawnDiagnosticRecord lastWorldDiagnostic = SpawnDiagnosticRecord.empty();
	private static final ThreadLocal<Boolean> BYPASS_FIND_SPAWN_HOOK = ThreadLocal.withInitial(() -> Boolean.FALSE);

	private VillageSpawnController() {
	}

	public static void clearRuntimeDiagnostics() {
		PLAYER_DIAGNOSTICS.clear();
		lastWorldDiagnostic = SpawnDiagnosticRecord.empty();
		VillageLocatorService.clearAbandonedCache();
	}

	public static SpawnDiagnosticRecord getDiagnosticForPlayer(UUID playerId) {
		if (playerId != null) {
			SpawnDiagnosticRecord rec = PLAYER_DIAGNOSTICS.get(playerId);
			if (rec != null && rec.hasRecord()) {
				return rec;
			}
		}
		return lastWorldDiagnostic;
	}

	public static boolean isBypassingFindSpawnHook() {
		return Boolean.TRUE.equals(BYPASS_FIND_SPAWN_HOOK.get());
	}

	/**
	 * Hooked from MinecraftServer.setInitialSpawn BEFORE initial spawn chunk loading.
	 * Returns true if a living Overworld village spawn was found and applied (caller should cancel vanilla spiral).
	 * Returns false to fall back cleanly to vanilla spawn selection.
	 */
	public static boolean tryResolveInitialWorldSpawn(
		ServerLevel level,
		ServerLevelData levelData,
		boolean generateBonusChest,
		LevelLoadListener loadListener
	) {
		if (level == null || levelData == null || !level.dimension().equals(Level.OVERWORLD)) {
			return false;
		}
		SpawnVillageConfig config = SpawnVillageConfigManager.get();
		ServerChunkCache chunkSource = level.getChunkSource();
		ChunkPos originChunk = chunkSource.getGenerator().getOrigin(chunkSource.randomState());
		BlockPos originPos = originChunk.getWorldPosition().offset(8, 0, 8);

		if (loadListener != null) {
			loadListener.start(LevelLoadListener.Stage.PREPARE_GLOBAL_SPAWN, 0);
			loadListener.updateFocus(level.dimension(), originChunk);
		}

		VillageLocatorService.SearchResult search = VillageLocatorService.findNearestLivingVillage(level, originPos, config);
		VillageSpawnSavedData savedData = VillageSpawnSavedData.get(level);

		if (search.found()) {
			BlockPos safePos = search.safeLandingPos();
			levelData.setSpawn(LevelData.RespawnData.of(level.dimension(), safePos, 0.0F, 0.0F));
			if (loadListener != null) {
				loadListener.updateFocus(level.dimension(), ChunkPos.containing(safePos));
			}

			if (generateBonusChest) {
				placeBonusChest(level, chunkSource, levelData);
			}

			if (loadListener != null) {
				loadListener.finish(LevelLoadListener.Stage.PREPARE_GLOBAL_SPAWN);
			}

			if (savedData != null) {
				savedData.recordInitialWorldSpawn(safePos, search.villageCenter(), search.usedRadiusChunks());
			}

			lastWorldDiagnostic = new SpawnDiagnosticRecord(
				true,
				null,
				null,
				RespawnResetReason.INITIAL_WORLD_SPAWN,
				config.respawnMode,
				originPos,
				true,
				search.villageCenter(),
				search.distanceBlocks(),
				search.distanceChunks(),
				search.usedRadiusChunks(),
				search.configuredMaxRadiusChunks(),
				search.abandonedSkipped(),
				search.evaluatedCandidates(),
				search.elapsedMs(),
				search.stopReason(),
				false,
				false,
				0,
				0,
				false,
				false,
				safePos,
				search.landingResult().solidGround(),
				search.landingResult().airVolume(),
				search.landingResult().skyVisible(),
				safePos,
				false,
				"none"
			);

			SpawnVillageMod.LOGGER.info(
				"Initial world spawn set to living village at {} (origin={}, tag={}, villageCenter={}, reached={}/{} chunks, stopReason={}, checked={}, skippedAbandoned={}, elapsed={}ms).",
				safePos.toShortString(),
				originPos.toShortString(),
				config.targetVillageTag,
				search.villageCenter().toShortString(),
				search.usedRadiusChunks(),
				search.configuredMaxRadiusChunks(),
				search.stopReason(),
				search.evaluatedCandidates(),
				search.abandonedSkipped(),
				search.elapsedMs()
			);
			return true;
		}

		// No village found within maxSearchRadiusChunks (or MSPT guard reached) -> record fallback and allow vanilla spawn
		if (savedData != null) {
			savedData.recordInitialWorldSpawn(null, null, search.usedRadiusChunks());
		}
		lastWorldDiagnostic = new SpawnDiagnosticRecord(
			true,
			null,
			null,
			RespawnResetReason.INITIAL_WORLD_SPAWN,
			config.respawnMode,
			originPos,
			false,
			null,
			0.0D,
			0.0D,
			search.usedRadiusChunks(),
			search.configuredMaxRadiusChunks(),
			search.abandonedSkipped(),
			search.evaluatedCandidates(),
			search.elapsedMs(),
			search.stopReason(),
			false,
			false,
			0,
			0,
			false,
			false,
			null,
			search.landingResult().solidGround(),
			search.landingResult().airVolume(),
			search.landingResult().skyVisible(),
			null,
			true,
			"Vanilla world spawn fallback: " + search.failureReason()
		);
		SpawnVillageMod.LOGGER.info(
			"No living village found for initial world spawn (origin={}, tag={}, reached={}/{} chunks, stopReason={}, checked={}, skippedAbandoned={}, elapsed={}ms); falling back to vanilla spawn.",
			originPos.toShortString(),
			config.targetVillageTag,
			search.usedRadiusChunks(),
			search.configuredMaxRadiusChunks(),
			search.stopReason(),
			search.evaluatedCandidates(),
			search.abandonedSkipped(),
			search.elapsedMs()
		);
		return false;
	}

	/**
	 * Hooked from PlayerSpawnFinder.findSpawn BEFORE player chunks load (e.g. PrepareSpawnTask on first join).
	 * Prevents random respawn-radius scatter from placing a player on a village roof or outside the resolved safe spot,
	 * and handles worlds created prior to mod installation.
	 */
	public static Optional<Vec3> tryResolvePreChunkLoadSpawn(ServerLevel level, BlockPos spawnSuggestion) {
		if (isBypassingFindSpawnHook() || level == null || spawnSuggestion == null || !level.dimension().equals(Level.OVERWORLD)) {
			return Optional.empty();
		}
		SpawnVillageConfig config = SpawnVillageConfigManager.get();
		VillageSpawnSavedData savedData = VillageSpawnSavedData.get(level);
		if (savedData == null) {
			return Optional.empty();
		}

		// Case 1: Initial village spawn was already determined during world creation
		BlockPos initialSpawn = savedData.getInitialWorldSpawnPos();
		if (initialSpawn != null && isCloseXZ(spawnSuggestion, initialSpawn, 2)) {
			SafeLandingFinder.LandingResult exactCheck = SafeLandingFinder.validateExactPos(level, initialSpawn);
			if (exactCheck.found()) {
				return Optional.of(Vec3.atBottomCenterOf(exactCheck.pos()));
			}
			// Re-resolve nearby open-sky safe spot around the village center if terrain changed
			BlockPos anchor = savedData.getInitialWorldVillageCenter() != null
				? savedData.getInitialWorldVillageCenter()
				: initialSpawn;
			SafeLandingFinder.LandingResult repaired = SafeLandingFinder.findSafeLanding(level, List.of(anchor), null, config);
			if (repaired.found()) {
				return Optional.of(Vec3.atBottomCenterOf(repaired.pos()));
			}
			return Optional.empty();
		}

		// Case 2: Pre-existing world (initialSpawnResolved == false) -> search nearest living village once before chunk load
		if (!savedData.isInitialSpawnResolved()) {
			VillageLocatorService.SearchResult search = VillageLocatorService.findNearestLivingVillage(level, spawnSuggestion, config);
			if (search.found()) {
				BlockPos safePos = search.safeLandingPos();
				savedData.recordInitialWorldSpawn(safePos, search.villageCenter(), search.usedRadiusChunks());
				lastWorldDiagnostic = new SpawnDiagnosticRecord(
					true,
					null,
					null,
					RespawnResetReason.FIRST_PLAYER_JOIN,
					config.respawnMode,
					spawnSuggestion,
					true,
					search.villageCenter(),
					search.distanceBlocks(),
					search.distanceChunks(),
					search.usedRadiusChunks(),
					search.configuredMaxRadiusChunks(),
					search.abandonedSkipped(),
					search.evaluatedCandidates(),
					search.elapsedMs(),
					search.stopReason(),
					false,
					false,
					0,
					0,
					false,
					false,
					safePos,
					search.landingResult().solidGround(),
					search.landingResult().airVolume(),
					search.landingResult().skyVisible(),
					safePos,
					false,
					"none"
				);
				return Optional.of(Vec3.atBottomCenterOf(safePos));
			} else {
				savedData.recordInitialWorldSpawn(null, null, search.usedRadiusChunks());
			}
		}

		return Optional.empty();
	}

	/**
	 * Tracks a joining player's initial Overworld coordinates and any existing Overworld respawn config.
	 * Leaves temporaryRespawnPos unset until the first reset-respawn so that a player who travels away
	 * and dies with an unset/destroyed respawn block searches around their death location first.
	 */
	public static void onPlayerJoined(ServerPlayer player) {
		if (player == null) {
			return;
		}
		MinecraftServer server = player.level().getServer();
		VillageSpawnSavedData savedData = VillageSpawnSavedData.get(server);
		if (savedData == null) {
			return;
		}
		PlayerSpawnState state = savedData.getOrCreatePlayerState(player.getUUID());
		boolean changed = false;
		if (player.level().dimension().equals(Level.OVERWORLD)) {
			changed |= state.setLastOverworldPos(player.blockPosition());
		}

		// Remember existing Overworld bed/forced respawn config if present
		ServerPlayer.RespawnConfig currentCfg = player.getRespawnConfig();
		if (currentCfg != null && currentCfg.respawnData().dimension().equals(Level.OVERWORLD)) {
			changed |= state.setLastOverworldRespawnConfig(currentCfg);
		}
		if (changed) {
			savedData.markModified();
		}
	}

	/**
	 * Tracks changes to a player's respawn position so Overworld beds are remembered across Nether/End anchor changes.
	 */
	public static void onSetRespawnPosition(ServerPlayer player, ServerPlayer.RespawnConfig newConfig) {
		if (player == null || newConfig == null) {
			return;
		}
		if (!newConfig.respawnData().dimension().equals(Level.OVERWORLD)) {
			return;
		}
		MinecraftServer server = player.level().getServer();
		VillageSpawnSavedData savedData = VillageSpawnSavedData.get(server);
		if (savedData == null) {
			return;
		}
		PlayerSpawnState state = savedData.getOrCreatePlayerState(player.getUUID());
		if (state.setLastOverworldRespawnConfig(newConfig)) {
			savedData.markModified();
		}
	}

	/**
	 * Tracks a player's last known Overworld coordinates when they leave the Overworld or move dimensions.
	 */
	public static void onPlayerChangedDimension(ServerPlayer player, ServerLevel origin, ServerLevel destination) {
		if (player == null) {
			return;
		}
		MinecraftServer server = player.level().getServer();
		VillageSpawnSavedData savedData = VillageSpawnSavedData.get(server);
		if (savedData == null) {
			return;
		}
		PlayerSpawnState state = savedData.getOrCreatePlayerState(player.getUUID());
		boolean changed = false;
		if (origin != null && origin.dimension().equals(Level.OVERWORLD)) {
			changed |= state.setLastOverworldPos(player.blockPosition());
		} else if (destination != null && destination.dimension().equals(Level.OVERWORLD)) {
			changed |= state.setLastOverworldPos(player.blockPosition());
		}
		if (changed) {
			savedData.markModified();
		}
	}

	/**
	 * Records exact death coordinates and dimension before respawn resolution runs.
	 */
	public static void onPlayerDeath(ServerPlayer player) {
		if (player == null) {
			return;
		}
		ServerLevel deathLevel = player.level();
		MinecraftServer server = deathLevel.getServer();
		VillageSpawnSavedData savedData = VillageSpawnSavedData.get(server);
		if (savedData == null) {
			return;
		}
		PlayerSpawnState state = savedData.getOrCreatePlayerState(player.getUUID());
		boolean changed = false;
		BlockPos deathPos = player.blockPosition().immutable();
		ResourceKey<Level> deathDim = deathLevel.dimension();
		changed |= state.setLastDeathPos(GlobalPos.of(deathDim, deathPos));
		if (deathDim.equals(Level.OVERWORLD)) {
			changed |= state.setLastOverworldPos(deathPos);
		}
		// Keep Overworld respawn config snapshot up to date
		ServerPlayer.RespawnConfig cfg = player.getRespawnConfig();
		if (cfg != null && cfg.respawnData().dimension().equals(Level.OVERWORLD)) {
			changed |= state.setLastOverworldRespawnConfig(cfg);
		}
		if (changed) {
			savedData.markModified();
		}
	}

	/**
	 * Records diagnostic state when a player's vanilla bed or respawn anchor succeeded without reset.
	 */
	public static void recordValidVanillaRespawn(ServerPlayer player, boolean useSpawnBlock, TeleportTransition result) {
		if (player == null || !useSpawnBlock || result == null || result.missingRespawnBlock()) {
			return;
		}
		ServerPlayer.RespawnConfig cfg = player.getRespawnConfig();
		if (cfg == null) {
			return;
		}
		ServerLevel deathLevel = player.level();
		MinecraftServer server = deathLevel.getServer();
		VillageSpawnSavedData savedData = VillageSpawnSavedData.get(server);
		PlayerSpawnState state = savedData != null ? savedData.getOrCreatePlayerState(player.getUUID()) : new PlayerSpawnState();
		GlobalPos recordedDeath = state.getLastDeathPos();
		BlockPos deathPos = recordedDeath != null ? recordedDeath.pos() : player.blockPosition().immutable();
		ResourceKey<Level> deathDim = recordedDeath != null ? recordedDeath.dimension() : deathLevel.dimension();
		boolean isCrossDimensionDeath = !deathDim.equals(Level.OVERWORLD);
		RespawnResetReason reason = isCrossDimensionDeath && result.newLevel().dimension().equals(Level.OVERWORLD)
			? RespawnResetReason.CROSS_DIMENSION_VALID_OVERWORLD
			: RespawnResetReason.VALID_VANILLA_RESPAWN;

		SpawnVillageConfig activeCfg = SpawnVillageConfigManager.get();
		PLAYER_DIAGNOSTICS.put(player.getUUID(), new SpawnDiagnosticRecord(
			true,
			deathPos,
			deathDim.identifier(),
			reason,
			activeCfg.respawnMode,
			deathPos,
			false,
			null,
			0.0D,
			0.0D,
			0,
			activeCfg.maxSearchRadiusChunks,
			0,
			0,
			0L,
			VillageLocatorService.SearchStopReason.NONE,
			false,
			false,
			0,
			0,
			false,
			false,
			state.getTemporaryRespawnPos(),
			true,
			true,
			false,
			BlockPos.containing(result.position()),
			false,
			"Vanilla respawn block valid"
		));
	}

	/**
	 * Redirected from TeleportTransition.missingRespawnBlock / TeleportTransition.createDefault inside
	 * ServerPlayer.findRespawnPositionAndUseSpawnBlock BEFORE vanilla world-spawn chunks are loaded.
	 * Intervenes ONLY on death respawns (useSpawnBlock == true).
	 */
	public static TeleportTransition resolveResetRespawnOrVanilla(
		ServerPlayer player,
		boolean useSpawnBlock,
		boolean missingRespawnBlockFlag,
		TeleportTransition.PostTeleportTransition postTeleportTransition
	) {
		if (player == null || !useSpawnBlock) {
			return callVanillaFallback(player, missingRespawnBlockFlag, postTeleportTransition);
		}

		ServerLevel deathLevel = player.level();
		MinecraftServer server = deathLevel.getServer();
		if (server == null) {
			return callVanillaFallback(player, missingRespawnBlockFlag, postTeleportTransition);
		}
		ServerLevel overworld = server.overworld();
		if (overworld == null) {
			return callVanillaFallback(player, missingRespawnBlockFlag, postTeleportTransition);
		}

		SpawnVillageConfig config = SpawnVillageConfigManager.get();
		VillageSpawnSavedData savedData = VillageSpawnSavedData.get(overworld);
		PlayerSpawnState state = savedData != null ? savedData.getOrCreatePlayerState(player.getUUID()) : new PlayerSpawnState();

		GlobalPos recordedDeath = state.getLastDeathPos();
		BlockPos deathPos = recordedDeath != null ? recordedDeath.pos() : player.blockPosition().immutable();
		ResourceKey<Level> deathDim = recordedDeath != null ? recordedDeath.dimension() : deathLevel.dimension();
		boolean isCrossDimensionDeath = !deathDim.equals(Level.OVERWORLD);

		ServerPlayer.RespawnConfig currentRespawnCfg = player.getRespawnConfig();
		RespawnResetReason resetReason = classifyResetReason(server, currentRespawnCfg, isCrossDimensionDeath);

		// Cross-dimension death Priority 1:
		// If the player had a previously recorded Overworld respawn config (e.g., bed before setting a now-destroyed Nether anchor),
		// check if that Overworld respawn location is STILL valid and respawn there first!
		if (isCrossDimensionDeath) {
			ServerPlayer.RespawnConfig rememberedOverworldCfg = state.getLastOverworldRespawnConfig();
			if (rememberedOverworldCfg != null && !isSameRespawnConfig(rememberedOverworldCfg, currentRespawnCfg)) {
				Optional<Vec3> validOverworldPos = findValidOverworldRespawnPos(overworld, rememberedOverworldCfg);
				if (validOverworldPos.isPresent()) {
					Vec3 target = validOverworldPos.get();
					// Restore the player's respawn config to their valid Overworld bed
					player.setRespawnPosition(rememberedOverworldCfg, false);
					PLAYER_DIAGNOSTICS.put(player.getUUID(), new SpawnDiagnosticRecord(
						true,
						deathPos,
						deathDim.identifier(),
						RespawnResetReason.CROSS_DIMENSION_VALID_OVERWORLD,
						config.respawnMode,
						deathPos,
						false,
						null,
						0.0D,
						0.0D,
						0,
						config.maxSearchRadiusChunks,
						0,
						0,
						0L,
						VillageLocatorService.SearchStopReason.NONE,
						false,
						false,
						0,
						0,
						false,
						false,
						state.getTemporaryRespawnPos(),
						true,
						true,
						false,
						BlockPos.containing(target),
						false,
						"Cross-dimension priority 1: valid Overworld respawn restored"
					));
					return new TeleportTransition(
						overworld,
						target,
						Vec3.ZERO,
						rememberedOverworldCfg.respawnData().yaw(),
						rememberedOverworldCfg.respawnData().pitch(),
						false,
						false,
						Set.of(),
						postTeleportTransition
					);
				}
			}
		}

		// Priority 2 (RECORD_TEMPORARY mode): Check temporary respawn location with mandatory survival check!
		boolean survivalCheckRan = false;
		boolean survivalStructurePresent = false;
		int survivalVillagerCount = 0;
		int survivalBedCount = 0;
		boolean survivalPassed = false;
		BlockPos tempPos = state.getTemporaryRespawnPos();
		BlockPos tempVillageCenter = state.getTemporaryVillageCenter();

		if (config.respawnMode == RespawnLocationMode.RECORD_TEMPORARY && tempPos != null) {
			survivalCheckRan = true;
			VillageSurvivalChecker.SurvivalResult survival = VillageSurvivalChecker.checkSurvival(
				overworld,
				tempPos,
				tempVillageCenter,
				config
			);
			survivalStructurePresent = survival.structurePresent();
			survivalVillagerCount = survival.villagerCount();
			survivalBedCount = survival.bedCount();
			survivalPassed = survival.survived();

			if (survivalPassed) {
				SafeLandingFinder.LandingResult landing = SafeLandingFinder.validateExactPos(overworld, tempPos);
				if (!landing.found()) {
					// If the exact block was covered/obstructed, resolve a new safe open-sky spot in the SAME surviving village
					List<BlockPos> anchors = tempVillageCenter != null
						? List.of(tempPos, tempVillageCenter)
						: List.of(tempPos);
					landing = SafeLandingFinder.findSafeLanding(overworld, anchors, survival.villageBounds(), config);
				}

				if (landing.found()) {
					BlockPos safePos = landing.pos();
					if (!safePos.equals(tempPos)) {
						state.setTemporaryRespawn(safePos, tempVillageCenter != null ? tempVillageCenter : safePos);
						if (savedData != null) {
							savedData.markModified();
						}
					}
					BlockPos reportedVillage = tempVillageCenter != null ? tempVillageCenter : safePos;
					BlockPos originForDistance = !isCrossDimensionDeath ? deathPos : reportedVillage;
					double distBlocks = Math.hypot(
						safePos.getX() - originForDistance.getX(),
						safePos.getZ() - originForDistance.getZ()
					);

					PLAYER_DIAGNOSTICS.put(player.getUUID(), new SpawnDiagnosticRecord(
						true,
						deathPos,
						deathDim.identifier(),
						resetReason,
						config.respawnMode,
						originForDistance,
						true,
						reportedVillage,
						distBlocks,
						distBlocks / 16.0D,
						0,
						config.maxSearchRadiusChunks,
						0,
						0,
						0L,
						VillageLocatorService.SearchStopReason.FOUND,
						true,
						survivalStructurePresent,
						survivalVillagerCount,
						survivalBedCount,
						true,
						false,
						safePos,
						landing.solidGround(),
						landing.airVolume(),
						landing.skyVisible(),
						safePos,
						false,
						"none"
					));

					return new TeleportTransition(
						overworld,
						Vec3.atBottomCenterOf(safePos),
						Vec3.ZERO,
						0.0F,
						0.0F,
						missingRespawnBlockFlag,
						false,
						Set.of(),
						postTeleportTransition
					);
				}
			}
		}

		// Priority 3: Staged village search (12 -> 16 -> 17..20, abandoned excluded)
		BlockPos searchOrigin = determineSearchOrigin(overworld, state, deathPos, isCrossDimensionDeath, config.respawnMode);
		VillageLocatorService.SearchResult search = VillageLocatorService.findNearestLivingVillage(overworld, searchOrigin, config);

		if (search.found()) {
			BlockPos safePos = search.safeLandingPos();
			boolean overwritten = false;
			if (config.respawnMode == RespawnLocationMode.RECORD_TEMPORARY) {
				state.setTemporaryRespawn(safePos, search.villageCenter());
				if (savedData != null) {
					savedData.markModified();
				}
				overwritten = true;
			}

			PLAYER_DIAGNOSTICS.put(player.getUUID(), new SpawnDiagnosticRecord(
				true,
				deathPos,
				deathDim.identifier(),
				resetReason,
				config.respawnMode,
				searchOrigin,
				true,
				search.villageCenter(),
				search.distanceBlocks(),
				search.distanceChunks(),
				search.usedRadiusChunks(),
				search.configuredMaxRadiusChunks(),
				search.abandonedSkipped(),
				search.evaluatedCandidates(),
				search.elapsedMs(),
				search.stopReason(),
				survivalCheckRan,
				survivalStructurePresent,
				survivalVillagerCount,
				survivalBedCount,
				survivalPassed,
				overwritten,
				state.getTemporaryRespawnPos(),
				search.landingResult().solidGround(),
				search.landingResult().airVolume(),
				search.landingResult().skyVisible(),
				safePos,
				false,
				"none"
			));

			return new TeleportTransition(
				overworld,
				Vec3.atBottomCenterOf(safePos),
				Vec3.ZERO,
				0.0F,
				0.0F,
				missingRespawnBlockFlag,
				false,
				Set.of(),
				postTeleportTransition
			);
		}

		// Fallback: No living village found within maxSearchRadiusChunks (or no safe landing available)
		if (config.fallbackMode == FallbackMode.NEAREST_SAFE_GROUND) {
			SafeLandingFinder.LandingResult fallbackSafe = SafeLandingFinder.findSafeLanding(
				overworld,
				List.of(searchOrigin),
				null,
				config
			);
			if (fallbackSafe.found()) {
				BlockPos safePos = fallbackSafe.pos();
				PLAYER_DIAGNOSTICS.put(player.getUUID(), new SpawnDiagnosticRecord(
					true,
					deathPos,
					deathDim.identifier(),
					resetReason,
					config.respawnMode,
					searchOrigin,
					false,
					null,
					0.0D,
					0.0D,
					search.usedRadiusChunks(),
					search.configuredMaxRadiusChunks(),
					search.abandonedSkipped(),
					search.evaluatedCandidates(),
					search.elapsedMs(),
					search.stopReason(),
					survivalCheckRan,
					survivalStructurePresent,
					survivalVillagerCount,
					survivalBedCount,
					survivalPassed,
					false,
					state.getTemporaryRespawnPos(),
					fallbackSafe.solidGround(),
					fallbackSafe.airVolume(),
					fallbackSafe.skyVisible(),
					safePos,
					true,
					"NEAREST_SAFE_GROUND fallback: " + search.failureReason()
				));
				return new TeleportTransition(
					overworld,
					Vec3.atBottomCenterOf(safePos),
					Vec3.ZERO,
					0.0F,
					0.0F,
					missingRespawnBlockFlag,
					false,
					Set.of(),
					postTeleportTransition
				);
			}
		}

		// VANILLA_WORLD_SPAWN fallback: invoke original vanilla transition with findSpawn hook bypassed
		TeleportTransition vanillaFallback = callVanillaFallback(player, missingRespawnBlockFlag, postTeleportTransition);
		PLAYER_DIAGNOSTICS.put(player.getUUID(), new SpawnDiagnosticRecord(
			true,
			deathPos,
			deathDim.identifier(),
			resetReason,
			config.respawnMode,
			searchOrigin,
			false,
			null,
			0.0D,
			0.0D,
			search.usedRadiusChunks(),
			search.configuredMaxRadiusChunks(),
			search.abandonedSkipped(),
			search.evaluatedCandidates(),
			search.elapsedMs(),
			search.stopReason(),
			survivalCheckRan,
			survivalStructurePresent,
			survivalVillagerCount,
			survivalBedCount,
			survivalPassed,
			false,
			state.getTemporaryRespawnPos(),
			search.landingResult().solidGround(),
			search.landingResult().airVolume(),
			search.landingResult().skyVisible(),
			BlockPos.containing(vanillaFallback.position()),
			true,
			"VANILLA_WORLD_SPAWN fallback: " + search.failureReason()
		));
		return vanillaFallback;
	}

	private static TeleportTransition callVanillaFallback(
		ServerPlayer player,
		boolean missingRespawnBlockFlag,
		TeleportTransition.PostTeleportTransition postTeleportTransition
	) {
		BYPASS_FIND_SPAWN_HOOK.set(Boolean.TRUE);
		try {
			return missingRespawnBlockFlag
				? TeleportTransition.missingRespawnBlock(player, postTeleportTransition)
				: TeleportTransition.createDefault(player, postTeleportTransition);
		} finally {
			BYPASS_FIND_SPAWN_HOOK.set(Boolean.FALSE);
		}
	}

	private static BlockPos determineSearchOrigin(
		ServerLevel overworld,
		PlayerSpawnState state,
		BlockPos deathPos,
		boolean isCrossDimensionDeath,
		RespawnLocationMode mode
	) {
		if (!isCrossDimensionDeath && deathPos != null) {
			return deathPos;
		}
		// Cross-dimension death (Nether / End): search in Overworld
		if (mode == RespawnLocationMode.RECORD_TEMPORARY && state.getTemporaryRespawnPos() != null) {
			return state.getTemporaryRespawnPos();
		}
		if (state.getLastOverworldPos() != null) {
			return state.getLastOverworldPos();
		}
		return overworld.getRespawnData().pos();
	}

	private static RespawnResetReason classifyResetReason(
		MinecraftServer server,
		ServerPlayer.RespawnConfig cfg,
		boolean isCrossDimensionDeath
	) {
		if (cfg == null) {
			return isCrossDimensionDeath ? RespawnResetReason.CROSS_DIMENSION_UNSET : RespawnResetReason.UNSET;
		}
		ResourceKey<Level> cfgDim = cfg.respawnData().dimension();
		if (cfgDim.equals(Level.NETHER)) {
			return isCrossDimensionDeath
				? RespawnResetReason.CROSS_DIMENSION_ANCHOR_MISSING
				: RespawnResetReason.ANCHOR_DESTROYED_OR_UNCHARGED;
		}
		ServerLevel cfgLevel = server.getLevel(cfgDim);
		if (cfgLevel != null) {
			BlockState state = cfgLevel.getBlockState(cfg.respawnData().pos());
			if (state.getBlock() instanceof RespawnAnchorBlock) {
				return isCrossDimensionDeath
					? RespawnResetReason.CROSS_DIMENSION_ANCHOR_MISSING
					: RespawnResetReason.ANCHOR_DESTROYED_OR_UNCHARGED;
			}
		}
		return isCrossDimensionDeath
			? RespawnResetReason.CROSS_DIMENSION_BED_MISSING
			: RespawnResetReason.BED_DESTROYED_OR_OBSTRUCTED;
	}

	/**
	 * Validates whether a saved Overworld RespawnConfig (bed or forced spawn) is still valid.
	 */
	private static Optional<Vec3> findValidOverworldRespawnPos(ServerLevel overworld, ServerPlayer.RespawnConfig cfg) {
		if (overworld == null || cfg == null || !cfg.respawnData().dimension().equals(Level.OVERWORLD)) {
			return Optional.empty();
		}
		BlockPos pos = cfg.respawnData().pos();
		overworld.getChunk(pos);
		BlockState state = overworld.getBlockState(pos);
		Block block = state.getBlock();

		if (block instanceof AbstractBedBlock bedBlock && bedBlock.getBedRule(overworld, pos).canSetSpawn(overworld)) {
			Direction facing = state.getValue(AbstractBedBlock.FACING);
			return AbstractBedBlock.findStandUpPosition(
				EntityTypes.PLAYER,
				overworld,
				pos,
				facing,
				cfg.respawnData().yaw()
			);
		}
		if (cfg.forced()) {
			boolean feetOk = block.isPossibleToRespawnInThis(state);
			BlockState aboveState = overworld.getBlockState(pos.above());
			boolean headOk = aboveState.getBlock().isPossibleToRespawnInThis(aboveState);
			if (feetOk && headOk) {
				return Optional.of(new Vec3(pos.getX() + 0.5D, pos.getY() + 0.1D, pos.getZ() + 0.5D));
			}
		}
		return Optional.empty();
	}

	private static boolean isSameRespawnConfig(ServerPlayer.RespawnConfig a, ServerPlayer.RespawnConfig b) {
		if (a == b) {
			return true;
		}
		if (a == null || b == null) {
			return false;
		}
		return a.isSamePosition(b);
	}

	private static boolean isCloseXZ(BlockPos a, BlockPos b, int tolerance) {
		return Math.abs(a.getX() - b.getX()) <= tolerance && Math.abs(a.getZ() - b.getZ()) <= tolerance;
	}

	private static void placeBonusChest(ServerLevel level, ServerChunkCache chunkSource, ServerLevelData levelData) {
		level.registryAccess()
			.lookup(Registries.FEATURE)
			.flatMap(registry -> registry.get(MiscOverworldFeatures.BONUS_CHEST))
			.ifPresent(holder -> holder.value().place(
				level,
				chunkSource.getGenerator(),
				level.getRandom(),
				levelData.getRespawnData().pos()
			));
	}
}
