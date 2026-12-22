package com.spawnvillage.core;

import com.spawnvillage.config.ConfigValidator;
import com.spawnvillage.config.SpawnVillageConfig;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureCheckResult;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.placement.ConcentricRingsStructurePlacement;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement;
import net.minecraft.world.level.levelgen.structure.placement.StructurePlacement;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Performs staged chunk-radius village search (default: 12 -> 16 -> 17 -> ... -> 256 chunks),
 * excluding abandoned (zombie) villages at ChunkStatus.STRUCTURE_STARTS before full chunk loading,
 * enforcing MSPT spike guards (time budget during both biome pre-checks and structure loads + candidate cap),
 * caching confirmed abandoned village chunks in memory for O(1) skips on repeated searches,
 * and resolving an open-sky safe landing coordinate inside the winning village.
 */
public final class VillageLocatorService {
	private static final int MAX_ABANDONED_CACHE_ENTRIES = 4096;
	private static final int BIOME_TIMEOUT_CHECK_INTERVAL_MASK = 15; // Check timeout every 16 biome pre-checks

	private static final LongSet ABANDONED_CHUNK_CACHE = new LongOpenHashSet();

	private VillageLocatorService() {
	}

	/**
	 * Clears the session-level abandoned village chunk cache (called on server start/stop and config reload).
	 */
	public static void clearAbandonedCache() {
		synchronized (ABANDONED_CHUNK_CACHE) {
			ABANDONED_CHUNK_CACHE.clear();
		}
	}

	public static int getAbandonedCacheSize() {
		synchronized (ABANDONED_CHUNK_CACHE) {
			return ABANDONED_CHUNK_CACHE.size();
		}
	}

	public static boolean isCachedAbandonedChunk(long packedChunkPos) {
		synchronized (ABANDONED_CHUNK_CACHE) {
			return ABANDONED_CHUNK_CACHE.contains(packedChunkPos);
		}
	}

	public static void markChunkAbandoned(long packedChunkPos) {
		synchronized (ABANDONED_CHUNK_CACHE) {
			if (ABANDONED_CHUNK_CACHE.size() < MAX_ABANDONED_CACHE_ENTRIES) {
				ABANDONED_CHUNK_CACHE.add(packedChunkPos);
			}
		}
	}

	public enum SearchStopReason {
		FOUND("command.spawnvillage.stop_reason.found", "Village Found"),
		MAX_RADIUS_REACHED("command.spawnvillage.stop_reason.max_radius_reached", "Max Search Radius Reached"),
		TIMEOUT_REACHED("command.spawnvillage.stop_reason.timeout_reached", "Search Timeout Guard Reached"),
		CANDIDATE_LIMIT_REACHED("command.spawnvillage.stop_reason.candidate_limit_reached", "Candidate Evaluation Limit Reached"),
		NO_SAFE_LANDING("command.spawnvillage.stop_reason.no_safe_landing", "No Safe Open-Sky Landing Found"),
		INVALID_TAG_OR_PLACEMENT("command.spawnvillage.stop_reason.invalid_tag", "Invalid Village Tag or Placement"),
		NONE("command.spawnvillage.stop_reason.none", "Not Executed");

		private final String translationKey;
		private final String fallbackText;

		SearchStopReason(String translationKey, String fallbackText) {
			this.translationKey = translationKey;
			this.fallbackText = fallbackText;
		}

		public String translationKey() {
			return translationKey;
		}

		public String fallbackText() {
			return fallbackText;
		}
	}

	public record SearchResult(
		boolean found,
		BlockPos villageCenter,
		BlockPos safeLandingPos,
		int usedRadiusChunks,
		int configuredMaxRadiusChunks,
		int abandonedSkipped,
		int evaluatedCandidates,
		long elapsedMs,
		double distanceBlocks,
		double distanceChunks,
		SafeLandingFinder.LandingResult landingResult,
		SearchStopReason stopReason,
		String failureReason
	) {
		public static SearchResult notFound(
			int reachedRadiusChunks,
			int configuredMaxRadiusChunks,
			int abandonedSkipped,
			int evaluatedCandidates,
			long elapsedMs,
			SearchStopReason stopReason,
			String failureReason
		) {
			return new SearchResult(
				false,
				null,
				null,
				reachedRadiusChunks,
				configuredMaxRadiusChunks,
				abandonedSkipped,
				evaluatedCandidates,
				elapsedMs,
				0.0D,
				0.0D,
				SafeLandingFinder.LandingResult.failed(false, false, false),
				stopReason,
				failureReason
			);
		}
	}

	private record CandidateChunk(
		ChunkPos chunkPos,
		StructurePlacement placement,
		Set<Holder<Structure>> structures,
		long distanceSqChunks
	) {
	}

	/**
	 * Pure MSPT budget helper (unit-testable without a running server).
	 */
	public static boolean isBudgetExceeded(long elapsedNanos, long timeoutNanos, int evaluatedCandidates, int maxCandidates) {
		if (timeoutNanos > 0L && elapsedNanos >= timeoutNanos) {
			return true;
		}
		return maxCandidates > 0 && evaluatedCandidates >= maxCandidates;
	}

	public static Optional<HolderSet<Structure>> resolveTargetVillageStructures(ServerLevel level, SpawnVillageConfig config) {
		if (level == null || config == null) {
			return Optional.empty();
		}
		String tagString = ConfigValidator.normalizeTagId(config.targetVillageTag);
		Identifier tagId = Identifier.tryParse(tagString);
		if (tagId == null) {
			return Optional.empty();
		}
		TagKey<Structure> tagKey = TagKey.create(Registries.STRUCTURE, tagId);
		Registry<Structure> registry = level.registryAccess().lookupOrThrow(Registries.STRUCTURE);
		return registry.get(tagKey).map(named -> named);
	}

	/**
	 * Executes staged chunk-radius search around originPos in the given Overworld level.
	 */
	public static SearchResult findNearestLivingVillage(ServerLevel overworld, BlockPos originPos, SpawnVillageConfig config) {
		if (overworld == null || originPos == null || config == null) {
			return SearchResult.notFound(0, 0, 0, 0, 0L, SearchStopReason.INVALID_TAG_OR_PLACEMENT, "Invalid search parameters");
		}
		int configuredMax = config.maxSearchRadiusChunks;
		Optional<HolderSet<Structure>> targetStructuresOpt = resolveTargetVillageStructures(overworld, config);
		if (targetStructuresOpt.isEmpty() || targetStructuresOpt.get().size() == 0) {
			return SearchResult.notFound(
				0,
				configuredMax,
				0,
				0,
				0L,
				SearchStopReason.INVALID_TAG_OR_PLACEMENT,
				"Target village tag resolved to zero structures: " + config.targetVillageTag
			);
		}

		HolderSet<Structure> targetStructures = targetStructuresOpt.get();
		ChunkGeneratorStructureState structureState = overworld.getChunkSource().getGeneratorState();
		structureState.ensureStructuresGenerated();

		Map<StructurePlacement, Set<Holder<Structure>>> placementToStructures = new HashMap<>();
		for (Holder<Structure> holder : targetStructures) {
			for (StructurePlacement placement : structureState.getPlacementsForStructure(holder)) {
				placementToStructures.computeIfAbsent(placement, p -> new HashSet<>()).add(holder);
			}
		}
		if (placementToStructures.isEmpty()) {
			return SearchResult.notFound(
				0,
				configuredMax,
				0,
				0,
				0L,
				SearchStopReason.INVALID_TAG_OR_PLACEMENT,
				"No structure placements registered for tag: " + config.targetVillageTag
			);
		}

		List<Integer> stages = VillageSearchStagePlanner.buildRadii(config);
		int effectiveMaxRadius = stages.get(stages.size() - 1);
		int originChunkX = originPos.getX() >> 4;
		int originChunkZ = originPos.getZ() >> 4;
		long seed = structureState.getLevelSeed();
		StructureManager structureManager = overworld.structureManager();

		long startNanos = System.nanoTime();
		long timeoutNanos = Math.max(100L, config.searchTimeoutMs) * 1_000_000L;
		int maxCandidates = Math.max(4, config.maxStructureCandidatesPerSearch);

		// Pre-collect and distance-sort all potential structure chunks up to effectiveMaxRadius ONCE
		List<CandidateChunk> allCandidates = collectCandidatesForRadius(
			structureState,
			placementToStructures,
			originChunkX,
			originChunkZ,
			effectiveMaxRadius,
			seed,
			new LongOpenHashSet()
		);
		allCandidates.sort(Comparator.comparingLong(CandidateChunk::distanceSqChunks));

		int candidateCursor = 0;
		int biomeChecks = 0;
		int abandonedSkipped = 0;
		int evaluatedCandidates = 0;
		int lastRadiusChecked = 0;
		boolean sawUnsafeVillage = false;

		for (int radiusChunks : stages) {
			long elapsedNanos = System.nanoTime() - startNanos;
			if (elapsedNanos >= timeoutNanos) {
				long elapsedMs = elapsedNanos / 1_000_000L;
				return SearchResult.notFound(
					lastRadiusChecked,
					configuredMax,
					abandonedSkipped,
					evaluatedCandidates,
					elapsedMs,
					SearchStopReason.TIMEOUT_REACHED,
					"Search timeout (" + elapsedMs + "ms / " + config.searchTimeoutMs + "ms) at radius " + lastRadiusChecked + "/" + configuredMax + " chunks."
				);
			}
			if (evaluatedCandidates >= maxCandidates) {
				long elapsedMs = elapsedNanos / 1_000_000L;
				return SearchResult.notFound(
					lastRadiusChecked,
					configuredMax,
					abandonedSkipped,
					evaluatedCandidates,
					elapsedMs,
					SearchStopReason.CANDIDATE_LIMIT_REACHED,
					"Candidate evaluation cap (" + evaluatedCandidates + "/" + maxCandidates + ") reached at radius " + lastRadiusChecked + "/" + configuredMax + " chunks."
				);
			}

			lastRadiusChecked = radiusChunks;
			long radiusSq = (long) radiusChunks * (long) radiusChunks;

			while (candidateCursor < allCandidates.size()
				&& allCandidates.get(candidateCursor).distanceSqChunks() <= radiusSq) {
				CandidateChunk candidate = allCandidates.get(candidateCursor++);
				ChunkPos chunkPos = candidate.chunkPos();
				long packedChunk = chunkPos.pack();

				// Option 4: O(1) skip for chunks already confirmed as abandoned villages in this session
				if (config.excludeAbandonedVillages && isCachedAbandonedChunk(packedChunk)) {
					abandonedSkipped++;
					continue;
				}

				// Option 3: Periodic timeout guard during biome pre-filtering (protects wide ocean/badlands searches)
				if ((++biomeChecks & BIOME_TIMEOUT_CHECK_INTERVAL_MASK) == 0) {
					long preCheckElapsed = System.nanoTime() - startNanos;
					if (preCheckElapsed >= timeoutNanos) {
						long elapsedMs = preCheckElapsed / 1_000_000L;
						return SearchResult.notFound(
							lastRadiusChecked,
							configuredMax,
							abandonedSkipped,
							evaluatedCandidates,
							elapsedMs,
							SearchStopReason.TIMEOUT_REACHED,
							"Search timeout (" + elapsedMs + "ms / " + config.searchTimeoutMs + "ms) during biome pre-check at radius " + lastRadiusChecked + "/" + configuredMax + " chunks."
						);
					}
				}

				// Pre-filter candidate structures with zero chunk loading first
				List<Holder<Structure>> possibleStructures = null;
				for (Holder<Structure> holder : candidate.structures()) {
					StructureCheckResult presence = structureManager.checkStructurePresence(
						chunkPos,
						holder.value(),
						candidate.placement(),
						false
					);
					if (presence != StructureCheckResult.START_NOT_PRESENT) {
						if (possibleStructures == null) {
							possibleStructures = new ArrayList<>(2);
						}
						possibleStructures.add(holder);
					}
				}
				if (possibleStructures == null) {
					continue;
				}

				// Enforce MSPT timeout & unique-candidate evaluation budget before loading STRUCTURE_STARTS
				long nowElapsedNanos = System.nanoTime() - startNanos;
				if (nowElapsedNanos >= timeoutNanos) {
					long elapsedMs = nowElapsedNanos / 1_000_000L;
					return SearchResult.notFound(
						lastRadiusChecked,
						configuredMax,
						abandonedSkipped,
						evaluatedCandidates,
						elapsedMs,
						SearchStopReason.TIMEOUT_REACHED,
						"Search timeout (" + elapsedMs + "ms / " + config.searchTimeoutMs + "ms) at radius " + lastRadiusChecked + "/" + configuredMax + " chunks."
					);
				}
				if (evaluatedCandidates >= maxCandidates) {
					long elapsedMs = nowElapsedNanos / 1_000_000L;
					return SearchResult.notFound(
						lastRadiusChecked,
						configuredMax,
						abandonedSkipped,
						evaluatedCandidates,
						elapsedMs,
						SearchStopReason.CANDIDATE_LIMIT_REACHED,
						"Candidate evaluation cap (" + evaluatedCandidates + "/" + maxCandidates + ") reached at radius " + lastRadiusChecked + "/" + configuredMax + " chunks."
					);
				}

				evaluatedCandidates++;

				// Load ChunkStatus.STRUCTURE_STARTS at most ONCE per candidate chunk
				ChunkAccess chunk = overworld.getChunk(chunkPos.x(), chunkPos.z(), ChunkStatus.STRUCTURE_STARTS, true);
				if (chunk == null) {
					continue;
				}

				boolean chunkHadAbandoned = false;
				boolean chunkHadLiving = false;

				for (Holder<Structure> holder : possibleStructures) {
					StructureStart start = structureManager.getStartForStructure(holder.value(), chunk);
					if (start == null || start.getPieces().isEmpty()) {
						continue;
					}

					// Option 5: Single-pass abandoned detection + prioritized landing anchor extraction
					AbandonedVillageDetector.VillagePieceAnalysis analysis = AbandonedVillageDetector.analyzeVillage(
						holder,
						start,
						candidate.placement(),
						chunkPos,
						config
					);
					if (analysis.abandoned()) {
						abandonedSkipped++;
						chunkHadAbandoned = true;
						continue;
					}

					chunkHadLiving = true;
					List<BlockPos> anchors = analysis.landingAnchors();
					BlockPos villageCenter = anchors.isEmpty() ? start.getBoundingBox().getCenter() : anchors.get(0);
					BoundingBox bounds = start.getBoundingBox();

					SafeLandingFinder.LandingResult landing = SafeLandingFinder.findSafeLanding(
						overworld,
						anchors.isEmpty() ? List.of(villageCenter) : anchors,
						bounds,
						config
					);
					if (landing.found()) {
						long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L;
						double distBlocks = Math.hypot(
							landing.pos().getX() - originPos.getX(),
							landing.pos().getZ() - originPos.getZ()
						);
						double distChunks = distBlocks / 16.0D;
						return new SearchResult(
							true,
							villageCenter,
							landing.pos(),
							radiusChunks,
							configuredMax,
							abandonedSkipped,
							evaluatedCandidates,
							elapsedMs,
							distBlocks,
							distChunks,
							landing,
							SearchStopReason.FOUND,
							"OK"
						);
					} else {
						sawUnsafeVillage = true;
					}
				}

				// Cache confirmed abandoned-only chunks for O(1) skip in future searches
				if (chunkHadAbandoned && !chunkHadLiving && config.excludeAbandonedVillages) {
					markChunkAbandoned(packedChunk);
				}
			}
		}

		long totalElapsedMs = (System.nanoTime() - startNanos) / 1_000_000L;
		if (sawUnsafeVillage) {
			return SearchResult.notFound(
				lastRadiusChecked,
				configuredMax,
				abandonedSkipped,
				evaluatedCandidates,
				totalElapsedMs,
				SearchStopReason.NO_SAFE_LANDING,
				"Village found within radius " + lastRadiusChecked + "/" + configuredMax + " chunks, but no safe open-sky landing coordinate was available."
			);
		}
		return SearchResult.notFound(
			lastRadiusChecked,
			configuredMax,
			abandonedSkipped,
			evaluatedCandidates,
			totalElapsedMs,
			SearchStopReason.MAX_RADIUS_REACHED,
			"No living village found up to max radius " + lastRadiusChecked + "/" + configuredMax + " chunks."
		);
	}

	private static List<CandidateChunk> collectCandidatesForRadius(
		ChunkGeneratorStructureState structureState,
		Map<StructurePlacement, Set<Holder<Structure>>> placementToStructures,
		int originChunkX,
		int originChunkZ,
		int radiusChunks,
		long seed,
		LongSet visitedChunks
	) {
		List<CandidateChunk> candidates = new ArrayList<>();
		LongSet stagedThisPass = new LongOpenHashSet();

		for (Map.Entry<StructurePlacement, Set<Holder<Structure>>> entry : placementToStructures.entrySet()) {
			StructurePlacement placement = entry.getKey();
			Set<Holder<Structure>> structures = entry.getValue();

			if (placement instanceof RandomSpreadStructurePlacement randomSpread) {
				int spacing = Math.max(1, randomSpread.spacing());
				int minGridX = Math.floorDiv(originChunkX - radiusChunks, spacing);
				int maxGridX = Math.floorDiv(originChunkX + radiusChunks, spacing);
				int minGridZ = Math.floorDiv(originChunkZ - radiusChunks, spacing);
				int maxGridZ = Math.floorDiv(originChunkZ + radiusChunks, spacing);

				for (int gx = minGridX; gx <= maxGridX; gx++) {
					for (int gz = minGridZ; gz <= maxGridZ; gz++) {
						ChunkPos candidate = randomSpread.getPotentialStructureChunk(seed, gx * spacing, gz * spacing);
						tryAddCandidate(
							structureState,
							placement,
							structures,
							originChunkX,
							originChunkZ,
							radiusChunks,
							candidate,
							visitedChunks,
							stagedThisPass,
							candidates
						);
					}
				}
			} else if (placement instanceof ConcentricRingsStructurePlacement concentric) {
				List<ChunkPos> ringPositions = structureState.getRingPositionsFor(concentric);
				if (ringPositions != null) {
					for (ChunkPos candidate : ringPositions) {
						tryAddCandidate(
							structureState,
							placement,
							structures,
							originChunkX,
							originChunkZ,
							radiusChunks,
							candidate,
							visitedChunks,
							stagedThisPass,
							candidates
						);
					}
				}
			} else {
				for (int dx = -radiusChunks; dx <= radiusChunks; dx++) {
					for (int dz = -radiusChunks; dz <= radiusChunks; dz++) {
						ChunkPos candidate = new ChunkPos(originChunkX + dx, originChunkZ + dz);
						tryAddCandidate(
							structureState,
							placement,
							structures,
							originChunkX,
							originChunkZ,
							radiusChunks,
							candidate,
							visitedChunks,
							stagedThisPass,
							candidates
						);
					}
				}
			}
		}

		return candidates;
	}

	private static void tryAddCandidate(
		ChunkGeneratorStructureState structureState,
		StructurePlacement placement,
		Set<Holder<Structure>> structures,
		int originChunkX,
		int originChunkZ,
		int radiusChunks,
		ChunkPos candidate,
		LongSet visitedChunks,
		LongSet stagedThisPass,
		List<CandidateChunk> output
	) {
		long key = candidate.pack();
		if (visitedChunks.contains(key) || stagedThisPass.contains(key)) {
			return;
		}
		if (!VillageSearchStagePlanner.isWithinChunkRadius(originChunkX, originChunkZ, candidate.x(), candidate.z(), radiusChunks)) {
			return;
		}
		if (!placement.isStructureChunk(structureState, candidate.x(), candidate.z())) {
			return;
		}
		stagedThisPass.add(key);
		long distSq = VillageSearchStagePlanner.chunkDistanceSquared(originChunkX, originChunkZ, candidate.x(), candidate.z());
		output.add(new CandidateChunk(candidate, placement, structures, distSq));
	}
}
