package com.spawnvillage.core;

import com.spawnvillage.config.SpawnVillageConfig;
import com.spawnvillage.mixin.ServerLevelAccessor;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.block.AbstractBedBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.phys.AABB;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/**
 * Verifies whether a recorded temporary respawn village is still alive and valid.
 * All three criteria must hold:
 * 1. Target village tag structure data exists at/covering the location (and is not abandoned)
 * 2. Living Villagers >= config.minSurvivingVillagers (default 2)
 * 3. Beds (BedPart.HEAD) >= config.minSurvivingBeds (default 2)
 *
 * Optimizations:
 * - Uses ChunkStatus.STRUCTURE_STARTS for 5x5 fallback structure lookup (avoids up to 25 full chunk loads)
 * - Skips ticket creation & managedBlock when all target chunks and entities are already loaded
 * - Releases temporary chunk ticket immediately if survival fails so abandoned/dead village chunks unload promptly
 */
public final class VillageSurvivalChecker {
	private static final long ENTITY_LOAD_TIMEOUT_NANOS = 750_000_000L; // 750ms max guard

	private VillageSurvivalChecker() {
	}

	public record SurvivalResult(
		boolean structurePresent,
		int villagerCount,
		int bedCount,
		boolean survived,
		BoundingBox villageBounds,
		String detail
	) {
	}

	private record TempTicket(ChunkPos centerChunk, int radius) {
	}

	/**
	 * Pure threshold evaluation helper (unit-testable without a running Minecraft server).
	 */
	public static boolean meetsSurvivalCriteria(
		boolean structurePresent,
		int villagerCount,
		int bedCount,
		int minVillagers,
		int minBeds
	) {
		return structurePresent && villagerCount >= minVillagers && bedCount >= minBeds;
	}

	/**
	 * Verifies village survival around the temporary respawn coordinate (and its recorded village center if known).
	 */
	public static SurvivalResult checkSurvival(
		ServerLevel overworld,
		BlockPos temporaryRespawnPos,
		BlockPos recordedVillageCenter,
		SpawnVillageConfig config
	) {
		if (overworld == null || temporaryRespawnPos == null || config == null) {
			return new SurvivalResult(false, 0, 0, false, null, "Invalid survival check arguments");
		}

		Optional<HolderSet<Structure>> targetStructuresOpt = VillageLocatorService.resolveTargetVillageStructures(overworld, config);
		if (targetStructuresOpt.isEmpty() || targetStructuresOpt.get().size() == 0) {
			return new SurvivalResult(false, 0, 0, false, null, "Target village tag has no matching structures");
		}
		HolderSet<Structure> targetStructures = targetStructuresOpt.get();

		// 1. Check target village tag structure data covering temporaryRespawnPos or recordedVillageCenter
		StructureMatch match = findMatchingVillageStructure(overworld, temporaryRespawnPos, recordedVillageCenter, targetStructures, config);
		if (match == null) {
			return new SurvivalResult(false, 0, 0, false, null, "No living target-tag village structure at temporary respawn");
		}

		int padding = Math.max(0, config.survivalCheckSearchPaddingBlocks);
		BoundingBox structureBox = match.start().getBoundingBox();
		BoundingBox searchBox = structureBox.inflatedBy(padding, 16, padding);

		// Ensure all chunks in the search box AND their entity sections are loaded (zero-wait if already loaded)
		TempTicket ticket = ensureChunksAndEntitiesLoaded(overworld, searchBox);

		// 2. Count living Villagers in the village search volume
		AABB entityAabb = new AABB(
			searchBox.minX(),
			Math.max(overworld.getMinY(), searchBox.minY()),
			searchBox.minZ(),
			searchBox.maxX() + 1.0D,
			Math.min(overworld.getMaxY(), searchBox.maxY()) + 1.0D,
			searchBox.maxZ() + 1.0D
		);
		List<Villager> villagers = overworld.getEntitiesOfClass(
			Villager.class,
			entityAabb,
			villager -> villager != null && villager.isAlive() && !villager.isRemoved()
		);
		int villagerCount = villagers.size();

		// 3. Count beds (HEAD parts only so each bed counts exactly once)
		int bedCount = countBedsInBox(overworld, searchBox);

		boolean survived = meetsSurvivalCriteria(
			true,
			villagerCount,
			bedCount,
			config.minSurvivingVillagers,
			config.minSurvivingBeds
		);

		// If the village did not survive, release the temporary loading ticket immediately
		if (!survived && ticket != null) {
			overworld.getChunkSource().removeTicketWithRadius(
				TicketType.PLAYER_SPAWN,
				ticket.centerChunk(),
				ticket.radius()
			);
		}

		String detail = survived
			? "Survived"
			: "Threshold unmet (villagers=" + villagerCount + "/" + config.minSurvivingVillagers
				+ ", beds=" + bedCount + "/" + config.minSurvivingBeds + ")";

		return new SurvivalResult(true, villagerCount, bedCount, survived, structureBox, detail);
	}

	private record StructureMatch(Holder<Structure> holder, StructureStart start) {
	}

	private static StructureMatch findMatchingVillageStructure(
		ServerLevel overworld,
		BlockPos tempPos,
		BlockPos villageCenter,
		HolderSet<Structure> targetStructures,
		SpawnVillageConfig config
	) {
		StructureManager manager = overworld.structureManager();
		BlockPos[] probePoints = villageCenter != null && !villageCenter.equals(tempPos)
			? new BlockPos[] { tempPos, villageCenter }
			: new BlockPos[] { tempPos };

		for (BlockPos probe : probePoints) {
			// Load only STRUCTURE_REFERENCES first so StructureManager.getStructureAt works without forcing full terrain if missing
			overworld.getChunk(probe.getX() >> 4, probe.getZ() >> 4, ChunkStatus.STRUCTURE_REFERENCES, true);
			for (Holder<Structure> holder : targetStructures) {
				StructureStart start = manager.getStructureAt(probe, holder.value());
				if (start != null && !start.getPieces().isEmpty()) {
					if (!AbandonedVillageDetector.isAbandonedOrExcluded(holder, start, config)) {
						return new StructureMatch(holder, start);
					}
				}
			}
		}

		// Fallback: check nearby chunks within 2 chunks using lightweight ChunkStatus.STRUCTURE_STARTS (no full chunk load!)
		ChunkPos centerChunk = ChunkPos.containing(villageCenter != null ? villageCenter : tempPos);
		for (int dx = -2; dx <= 2; dx++) {
			for (int dz = -2; dz <= 2; dz++) {
				ChunkAccess chunk = overworld.getChunk(centerChunk.x() + dx, centerChunk.z() + dz, ChunkStatus.STRUCTURE_STARTS, true);
				if (chunk == null) {
					continue;
				}
				for (Holder<Structure> holder : targetStructures) {
					StructureStart start = manager.getStartForStructure(holder.value(), chunk);
					if (start != null && !start.getPieces().isEmpty()) {
						BoundingBox expanded = start.getBoundingBox().inflatedBy(Math.max(16, config.survivalCheckSearchPaddingBlocks));
						if (expanded.isInside(tempPos) || (villageCenter != null && expanded.isInside(villageCenter))) {
							if (!AbandonedVillageDetector.isAbandonedOrExcluded(holder, start, config)) {
								return new StructureMatch(holder, start);
							}
						}
					}
				}
			}
		}

		return null;
	}

	/**
	 * Ensures all chunks and entity sections inside box are loaded.
	 * Returns null without adding any ticket or blocking when all chunks & entities are already loaded.
	 */
	private static TempTicket ensureChunksAndEntitiesLoaded(ServerLevel overworld, BoundingBox box) {
		int minChunkX = box.minX() >> 4;
		int maxChunkX = box.maxX() >> 4;
		int minChunkZ = box.minZ() >> 4;
		int maxChunkZ = box.maxZ() >> 4;

		ServerChunkCache chunkSource = overworld.getChunkSource();
		if (areAllChunksAndEntitiesLoaded(overworld, chunkSource, minChunkX, maxChunkX, minChunkZ, maxChunkZ)) {
			((ServerLevelAccessor) overworld).spawnvillage$getEntityManager().processPendingLoads();
			return null;
		}

		int centerChunkX = (minChunkX + maxChunkX) >> 1;
		int centerChunkZ = (minChunkZ + maxChunkZ) >> 1;
		int radius = Math.max(
			Math.max(Math.abs(maxChunkX - centerChunkX), Math.abs(centerChunkX - minChunkX)),
			Math.max(Math.abs(maxChunkZ - centerChunkZ), Math.abs(centerChunkZ - minChunkZ))
		);
		int clampedRadius = Math.min(6, Math.max(1, radius));
		ChunkPos centerChunk = new ChunkPos(centerChunkX, centerChunkZ);

		CompletableFuture<?> loadFuture = chunkSource.addTicketAndLoadWithRadius(
			TicketType.PLAYER_SPAWN,
			centerChunk,
			clampedRadius
		);

		MinecraftServer server = overworld.getServer();
		long deadline = System.nanoTime() + ENTITY_LOAD_TIMEOUT_NANOS;

		if (server != null) {
			server.managedBlock(() -> loadFuture.isDone() || System.nanoTime() >= deadline);
		}

		for (int cx = minChunkX; cx <= maxChunkX; cx++) {
			for (int cz = minChunkZ; cz <= maxChunkZ; cz++) {
				if (chunkSource.getChunkNow(cx, cz) == null) {
					overworld.getChunk(cx, cz);
				}
			}
		}

		// Pump pending entity section loads from disk until all chunks in box have entities loaded (or safety deadline)
		if (server != null) {
			server.managedBlock(() -> {
				((ServerLevelAccessor) overworld).spawnvillage$getEntityManager().processPendingLoads();
				if (System.nanoTime() >= deadline) {
					return true;
				}
				for (int cx = minChunkX; cx <= maxChunkX; cx++) {
					for (int cz = minChunkZ; cz <= maxChunkZ; cz++) {
						if (!overworld.areEntitiesLoaded(ChunkPos.pack(cx, cz))) {
							return false;
						}
					}
				}
				return true;
			});
		}
		((ServerLevelAccessor) overworld).spawnvillage$getEntityManager().processPendingLoads();
		return new TempTicket(centerChunk, clampedRadius);
	}

	private static boolean areAllChunksAndEntitiesLoaded(
		ServerLevel overworld,
		ServerChunkCache chunkSource,
		int minChunkX,
		int maxChunkX,
		int minChunkZ,
		int maxChunkZ
	) {
		for (int cx = minChunkX; cx <= maxChunkX; cx++) {
			for (int cz = minChunkZ; cz <= maxChunkZ; cz++) {
				if (chunkSource.getChunkNow(cx, cz) == null || !overworld.areEntitiesLoaded(ChunkPos.pack(cx, cz))) {
					return false;
				}
			}
		}
		return true;
	}

	/**
	 * Counts bed HEAD blocks inside the bounding box using section palette pre-filtering (LevelChunkSection.maybeHas)
	 * so empty/non-bed sections are skipped in O(1) time.
	 */
	private static int countBedsInBox(ServerLevel level, BoundingBox box) {
		int minX = box.minX();
		int maxX = box.maxX();
		int minY = Math.max(level.getMinY(), box.minY());
		int maxY = Math.min(level.getMaxY() - 1, box.maxY());
		int minZ = box.minZ();
		int maxZ = box.maxZ();

		int minChunkX = minX >> 4;
		int maxChunkX = maxX >> 4;
		int minChunkZ = minZ >> 4;
		int maxChunkZ = maxZ >> 4;

		int bedCount = 0;

		for (int cx = minChunkX; cx <= maxChunkX; cx++) {
			for (int cz = minChunkZ; cz <= maxChunkZ; cz++) {
				LevelChunk chunk = level.getChunk(cx, cz);
				LevelChunkSection[] sections = chunk.getSections();
				int chunkOriginX = cx << 4;
				int chunkOriginZ = cz << 4;

				int localMinX = Math.max(0, minX - chunkOriginX);
				int localMaxX = Math.min(15, maxX - chunkOriginX);
				int localMinZ = Math.max(0, minZ - chunkOriginZ);
				int localMaxZ = Math.min(15, maxZ - chunkOriginZ);

				for (int sectionIdx = 0; sectionIdx < sections.length; sectionIdx++) {
					LevelChunkSection section = sections[sectionIdx];
					if (section == null || section.hasOnlyAir()) {
						continue;
					}
					int sectionMinY = chunk.getSectionYFromSectionIndex(sectionIdx) << 4;
					int sectionMaxY = sectionMinY + 15;
					if (sectionMaxY < minY || sectionMinY > maxY) {
						continue;
					}
					if (!section.maybeHas(state -> state.is(BlockTags.BEDS))) {
						continue;
					}

					int localMinY = Math.max(0, minY - sectionMinY);
					int localMaxY = Math.min(15, maxY - sectionMinY);
					for (int ly = localMinY; ly <= localMaxY; ly++) {
						for (int lz = localMinZ; lz <= localMaxZ; lz++) {
							for (int lx = localMinX; lx <= localMaxX; lx++) {
								BlockState state = section.getBlockState(lx, ly, lz);
								if (isCountableBedHead(state)) {
									bedCount++;
								}
							}
						}
					}
				}
			}
		}

		return bedCount;
	}

	private static boolean isCountableBedHead(BlockState state) {
		if (!state.is(BlockTags.BEDS)) {
			return false;
		}
		if (state.hasProperty(AbstractBedBlock.PART)) {
			return state.getValue(AbstractBedBlock.PART) == BedPart.HEAD;
		}
		return true;
	}
}
