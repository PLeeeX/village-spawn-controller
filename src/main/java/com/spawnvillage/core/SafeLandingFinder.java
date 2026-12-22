package com.spawnvillage.core;

import com.spawnvillage.config.SpawnVillageConfig;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.List;

/**
 * Resolves a safe open-sky landing coordinate:
 * 1. Solid, non-hazardous, fluid-free ground block underfoot
 * 2. Air / non-solid, fluid-free, hazard-free body volume (feet + head + player AABB)
 * 3. Unobstructed sky directly overhead (no roof, canopy, or cave ceiling)
 *
 * Uses single-pass spiral evaluation (capturing the nearest safe fallback while searching for
 * preferred road/natural ground blocks) and local LevelChunk caching to minimize chunk lookups.
 */
public final class SafeLandingFinder {
	private static final double PLAYER_HALF_WIDTH = 0.3D;
	private static final double PLAYER_HEIGHT = 1.8D;
	private static final int PREFERRED_GROUND_EARLY_STOP_RADIUS = 12;

	private SafeLandingFinder() {
	}

	public record LandingResult(
		boolean found,
		BlockPos pos,
		boolean solidGround,
		boolean airVolume,
		boolean skyVisible
	) {
		public static LandingResult success(BlockPos pos) {
			return new LandingResult(true, pos.immutable(), true, true, true);
		}

		public static LandingResult failed(boolean solidGround, boolean airVolume, boolean skyVisible) {
			return new LandingResult(false, null, solidGround, airVolume, skyVisible);
		}
	}

	private record ColumnEval(
		boolean safe,
		boolean preferredGround,
		BlockPos pos,
		boolean solidGround,
		boolean airVolume,
		boolean skyVisible
	) {
		static ColumnEval unsafe(boolean solidGround, boolean airVolume, boolean skyVisible) {
			return new ColumnEval(false, false, null, solidGround, airVolume, skyVisible);
		}

		static ColumnEval safe(BlockPos pos, boolean preferredGround) {
			return new ColumnEval(true, preferredGround, pos.immutable(), true, true, true);
		}
	}

	/**
	 * Lightweight local cache for the most recently accessed LevelChunk during a single landing search.
	 */
	private static final class ChunkLookupCache {
		private final ServerLevel level;
		private int lastChunkX = Integer.MIN_VALUE;
		private int lastChunkZ = Integer.MIN_VALUE;
		private LevelChunk lastChunk;

		ChunkLookupCache(ServerLevel level) {
			this.level = level;
		}

		LevelChunk getChunkForBlock(int blockX, int blockZ) {
			int cx = blockX >> 4;
			int cz = blockZ >> 4;
			if (lastChunk != null && cx == lastChunkX && cz == lastChunkZ) {
				return lastChunk;
			}
			lastChunk = level.getChunk(cx, cz);
			lastChunkX = cx;
			lastChunkZ = cz;
			return lastChunk;
		}
	}

	/**
	 * Finds a safe landing coordinate around prioritized anchor points (e.g., village meeting point, streets, center)
	 * in a single pass: immediately returns on preferred road/natural ground, while retaining the closest safe
	 * non-preferred surface so no duplicate Pass-2 spiral scan is ever needed.
	 */
	public static LandingResult findSafeLanding(
		ServerLevel level,
		List<BlockPos> priorityAnchors,
		BoundingBox preferredBounds,
		SpawnVillageConfig config
	) {
		if (level == null || priorityAnchors == null || priorityAnchors.isEmpty()) {
			return LandingResult.failed(false, false, false);
		}
		boolean yCorrection = config == null || config.safeYCorrectionEnabled;
		int maxRadius = config == null ? 24 : Math.max(0, config.safeLandingSearchRadiusBlocks);
		ChunkLookupCache chunkCache = new ChunkLookupCache(level);

		if (!yCorrection) {
			BlockPos primary = priorityAnchors.get(0);
			ColumnEval direct = evaluateColumnSinglePass(level, chunkCache, primary.getX(), primary.getZ());
			return direct.safe()
				? LandingResult.success(direct.pos())
				: LandingResult.failed(direct.solidGround(), direct.airVolume(), direct.skyVisible());
		}

		BlockPos bestFallback = null;

		// 1. Evaluate prioritized anchors (meeting point, streets, center) in one pass
		for (BlockPos anchor : priorityAnchors) {
			ColumnEval eval = evaluateColumnSinglePass(level, chunkCache, anchor.getX(), anchor.getZ());
			if (eval.safe()) {
				if (eval.preferredGround()) {
					return LandingResult.success(eval.pos());
				}
				if (bestFallback == null) {
					bestFallback = eval.pos();
				}
			}
		}

		// 2. Single-pass spiral outward around primary anchor within preferredBounds
		BlockPos origin = priorityAnchors.get(0);
		LandingResult boundedSpiral = searchSpiralSinglePass(level, chunkCache, origin, maxRadius, preferredBounds, bestFallback);
		if (boundedSpiral.found()) {
			return boundedSpiral;
		}

		// 3. Only if preferredBounds excluded all safe positions, retry once unbounded
		if (preferredBounds != null) {
			LandingResult unbounded = searchSpiralSinglePass(level, chunkCache, origin, maxRadius, null, null);
			if (unbounded.found()) {
				return unbounded;
			}
		}

		return LandingResult.failed(false, false, false);
	}

	/**
	 * Checks whether an exact existing coordinate still satisfies all 3 landing safety criteria.
	 */
	public static LandingResult validateExactPos(ServerLevel level, BlockPos feetPos) {
		if (level == null || feetPos == null) {
			return LandingResult.failed(false, false, false);
		}
		if (!level.getWorldBorder().isWithinBounds(feetPos)) {
			return LandingResult.failed(false, false, false);
		}
		if (feetPos.getY() <= level.getMinY() + 1 || feetPos.getY() >= level.getMaxY() - 2) {
			return LandingResult.failed(false, false, false);
		}
		LevelChunk chunk = level.getChunk(feetPos.getX() >> 4, feetPos.getZ() >> 4);

		BlockState groundState = chunk.getBlockState(feetPos.below());
		boolean solid = isSafeSolidGround(level, feetPos.below(), groundState);
		boolean air = isSafeBodyVolume(level, chunk, feetPos);
		boolean sky = hasClearSkyAbove(level, chunk, feetPos);
		if (solid && air && sky) {
			return LandingResult.success(feetPos);
		}
		return LandingResult.failed(solid, air, sky);
	}

	private static LandingResult searchSpiralSinglePass(
		ServerLevel level,
		ChunkLookupCache chunkCache,
		BlockPos origin,
		int maxRadius,
		BoundingBox bounds,
		BlockPos initialFallback
	) {
		BlockPos bestFallback = initialFallback;
		int earlyStopRadius = Math.min(PREFERRED_GROUND_EARLY_STOP_RADIUS, maxRadius);

		for (int radius = 0; radius <= maxRadius; radius++) {
			if (radius == 0) {
				ColumnEval res = evaluateColumnIfInBounds(level, chunkCache, origin.getX(), origin.getZ(), bounds);
				if (res.safe()) {
					if (res.preferredGround()) {
						return LandingResult.success(res.pos());
					}
					if (bestFallback == null) {
						bestFallback = res.pos();
					}
				}
			} else {
				// Walk each perimeter edge sequentially (top -> bottom -> left -> right) so ChunkLookupCache
				// stays inside the same chunk along each edge instead of ping-ponging across chunk borders.
				for (int dx = -radius; dx <= radius; dx++) {
					ColumnEval top = evaluateColumnIfInBounds(level, chunkCache, origin.getX() + dx, origin.getZ() - radius, bounds);
					if (top.safe()) {
						if (top.preferredGround()) {
							return LandingResult.success(top.pos());
						}
						if (bestFallback == null) {
							bestFallback = top.pos();
						}
					}
				}
				for (int dx = -radius; dx <= radius; dx++) {
					ColumnEval bottom = evaluateColumnIfInBounds(level, chunkCache, origin.getX() + dx, origin.getZ() + radius, bounds);
					if (bottom.safe()) {
						if (bottom.preferredGround()) {
							return LandingResult.success(bottom.pos());
						}
						if (bestFallback == null) {
							bestFallback = bottom.pos();
						}
					}
				}
				for (int dz = -radius + 1; dz <= radius - 1; dz++) {
					ColumnEval left = evaluateColumnIfInBounds(level, chunkCache, origin.getX() - radius, origin.getZ() + dz, bounds);
					if (left.safe()) {
						if (left.preferredGround()) {
							return LandingResult.success(left.pos());
						}
						if (bestFallback == null) {
							bestFallback = left.pos();
						}
					}
				}
				for (int dz = -radius + 1; dz <= radius - 1; dz++) {
					ColumnEval right = evaluateColumnIfInBounds(level, chunkCache, origin.getX() + radius, origin.getZ() + dz, bounds);
					if (right.safe()) {
						if (right.preferredGround()) {
							return LandingResult.success(right.pos());
						}
						if (bestFallback == null) {
							bestFallback = right.pos();
						}
					}
				}
			}

			// If we already found a safe open-sky fallback close to center and no preferred road/ground
			// appeared within the inner radius, return it immediately to avoid outer-ring chunk loading.
			if (bestFallback != null && radius >= earlyStopRadius) {
				return LandingResult.success(bestFallback);
			}
		}

		if (bestFallback != null) {
			return LandingResult.success(bestFallback);
		}
		return LandingResult.failed(false, false, false);
	}

	private static ColumnEval evaluateColumnIfInBounds(
		ServerLevel level,
		ChunkLookupCache chunkCache,
		int x,
		int z,
		BoundingBox bounds
	) {
		if (bounds != null) {
			int pad = 8;
			if (x < bounds.minX() - pad || x > bounds.maxX() + pad || z < bounds.minZ() - pad || z > bounds.maxZ() + pad) {
				return ColumnEval.unsafe(false, false, false);
			}
		}
		return evaluateColumnSinglePass(level, chunkCache, x, z);
	}

	/**
	 * Evaluates the top open-sky landing position in column (x, z) using cached LevelChunk access.
	 */
	private static ColumnEval evaluateColumnSinglePass(ServerLevel level, ChunkLookupCache chunkCache, int x, int z) {
		if (!level.getWorldBorder().isWithinBounds(x, z)) {
			return ColumnEval.unsafe(false, false, false);
		}
		LevelChunk chunk = chunkCache.getChunkForBlock(x, z);
		int surfaceY = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x & 15, z & 15) + 1;
		int minY = level.getMinY() + 1;
		int maxY = level.getMaxY() - 2;
		if (surfaceY <= minY || surfaceY >= maxY) {
			return ColumnEval.unsafe(false, false, false);
		}

		// Descend from surfaceY through passable non-solid blocks (e.g., short grass, flowers, snow layer)
		BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos(x, Math.min(surfaceY, maxY), z);
		BlockPos.MutableBlockPos belowPos = new BlockPos.MutableBlockPos(x, cursor.getY() - 1, z);
		int descendLimit = 12;
		BlockState belowState = chunk.getBlockState(belowPos);
		while (cursor.getY() > minY && descendLimit-- > 0) {
			if (!belowState.getFluidState().isEmpty()) {
				return ColumnEval.unsafe(false, false, true);
			}
			if (!belowState.getCollisionShape(level, belowPos).isEmpty()) {
				break;
			}
			cursor.move(Direction.DOWN);
			belowPos.move(Direction.DOWN);
			belowState = chunk.getBlockState(belowPos);
		}

		BlockPos feetPos = cursor.immutable();
		BlockPos groundPos = belowPos.immutable();
		if (!isSafeSolidGround(level, groundPos, belowState)) {
			return ColumnEval.unsafe(false, false, false);
		}
		if (!isSafeBodyVolume(level, chunk, feetPos)) {
			return ColumnEval.unsafe(true, false, false);
		}
		if (!hasClearSkyAbove(level, chunk, feetPos)) {
			return ColumnEval.unsafe(true, true, false);
		}
		return ColumnEval.safe(feetPos, isPreferredVillageGround(belowState));
	}

	private static boolean isSafeSolidGround(ServerLevel level, BlockPos groundPos, BlockState state) {
		if (state.isAir() || !state.getFluidState().isEmpty()) {
			return false;
		}
		if (isHazardousGround(state)) {
			return false;
		}
		// Never land on leaves, fences, walls, trapdoors, beds, slabs, stairs, or doors
		if (state.is(BlockTags.LEAVES)
			|| state.is(BlockTags.FENCES)
			|| state.is(BlockTags.WALLS)
			|| state.is(BlockTags.TRAPDOORS)
			|| state.is(BlockTags.BEDS)
			|| state.is(BlockTags.SLABS)
			|| state.is(BlockTags.STAIRS)
			|| state.is(BlockTags.DOORS)) {
			return false;
		}

		VoxelShape shape = state.getCollisionShape(level, groundPos);
		if (shape.isEmpty()) {
			return false;
		}
		double widthX = shape.max(Direction.Axis.X) - shape.min(Direction.Axis.X);
		double widthZ = shape.max(Direction.Axis.Z) - shape.min(Direction.Axis.Z);
		double topY = shape.max(Direction.Axis.Y);
		return widthX >= 0.75D && widthZ >= 0.75D && topY >= 0.5D;
	}

	private static boolean isPreferredVillageGround(BlockState state) {
		return state.is(Blocks.DIRT_PATH)
			|| state.is(Blocks.GRASS_BLOCK)
			|| state.is(Blocks.DIRT)
			|| state.is(Blocks.COARSE_DIRT)
			|| state.is(Blocks.PODZOL)
			|| state.is(Blocks.SAND)
			|| state.is(Blocks.SANDSTONE)
			|| state.is(Blocks.SMOOTH_SANDSTONE)
			|| state.is(Blocks.COBBLESTONE)
			|| state.is(Blocks.MOSSY_COBBLESTONE)
			|| state.is(Blocks.GRAVEL)
			|| state.is(Blocks.STONE)
			|| state.is(Blocks.SNOW_BLOCK)
			|| state.is(Blocks.PACKED_ICE)
			|| state.is(Blocks.TERRACOTTA);
	}

	private static boolean isHazardousGround(BlockState state) {
		return state.is(Blocks.MAGMA_BLOCK)
			|| state.is(Blocks.CACTUS)
			|| state.is(Blocks.CAMPFIRE)
			|| state.is(Blocks.SOUL_CAMPFIRE)
			|| state.is(Blocks.FIRE)
			|| state.is(Blocks.SOUL_FIRE)
			|| state.is(Blocks.LAVA)
			|| state.is(Blocks.POWDER_SNOW)
			|| state.is(Blocks.SWEET_BERRY_BUSH)
			|| state.is(Blocks.WITHER_ROSE)
			|| state.is(Blocks.POINTED_DRIPSTONE)
			|| state.is(Blocks.STONECUTTER)
			|| state.is(Blocks.NETHER_PORTAL)
			|| state.is(Blocks.END_PORTAL);
	}

	private static boolean isSafeBodyVolume(ServerLevel level, LevelChunk chunk, BlockPos feetPos) {
		BlockPos headPos = feetPos.above();
		if (!isPassableSafeSpace(level, chunk, feetPos) || !isPassableSafeSpace(level, chunk, headPos)) {
			return false;
		}
		AABB playerBox = new AABB(
			feetPos.getX() + 0.5D - PLAYER_HALF_WIDTH,
			feetPos.getY() + 0.01D,
			feetPos.getZ() + 0.5D - PLAYER_HALF_WIDTH,
			feetPos.getX() + 0.5D + PLAYER_HALF_WIDTH,
			feetPos.getY() + PLAYER_HEIGHT,
			feetPos.getZ() + 0.5D + PLAYER_HALF_WIDTH
		);
		return level.noCollision(playerBox);
	}

	private static boolean isPassableSafeSpace(ServerLevel level, LevelChunk chunk, BlockPos pos) {
		BlockState state = chunk.getBlockState(pos);
		if (!state.getFluidState().isEmpty()) {
			return false;
		}
		if (isHazardousGround(state) || state.is(Blocks.COBWEB)) {
			return false;
		}
		return state.getCollisionShape(level, pos).isEmpty();
	}

	/**
	 * Verifies that there is NOTHING overhead (no roof, canopy, overhang, or cave ceiling).
	 * Uses LevelChunk heightmaps directly to avoid redundant ServerLevel chunk lookups.
	 */
	private static boolean hasClearSkyAbove(ServerLevel level, LevelChunk chunk, BlockPos feetPos) {
		int x = feetPos.getX();
		int z = feetPos.getZ();
		int localX = x & 15;
		int localZ = z & 15;
		int worldSurfaceY = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, localX, localZ) + 1;
		int motionBlockingY = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, localX, localZ) + 1;

		// No motion-blocking block (including leaves, glass, roofs, ceilings) may exist at or above feetPos
		if (motionBlockingY > feetPos.getY()) {
			return false;
		}

		BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos(x, feetPos.getY() + 2, z);
		int topCheckY = Math.min(level.getMaxY() - 1, Math.max(worldSurfaceY, feetPos.getY() + 2));
		while (cursor.getY() <= topCheckY) {
			BlockState state = chunk.getBlockState(cursor);
			if (!state.isAir()) {
				return false;
			}
			cursor.move(Direction.UP);
		}
		return true;
	}
}
