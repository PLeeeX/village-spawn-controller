package com.spawnvillage.core;

import com.spawnvillage.config.SpawnVillageConfig;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Computes the staged search radii in chunks (default: 12 -> 16 -> 17 -> ... -> 256)
 * and chunk-space distance utilities.
 */
public final class VillageSearchStagePlanner {
	public static final int DEFAULT_INITIAL_RADIUS = 12;
	public static final int DEFAULT_SECOND_RADIUS = 16;
	public static final int DEFAULT_STEP = 1;
	public static final int DEFAULT_MAX_RADIUS = 256;

	private VillageSearchStagePlanner() {
	}

	/**
	 * Builds the ordered, strictly increasing list of chunk radii to search.
	 * With default config (initial=12, second=16, step=1, max=256), returns [12, 16, 17, 18, ..., 256].
	 */
	public static List<Integer> buildRadii(SpawnVillageConfig config) {
		if (config == null) {
			return buildRadii(DEFAULT_INITIAL_RADIUS, DEFAULT_SECOND_RADIUS, DEFAULT_STEP, DEFAULT_MAX_RADIUS);
		}
		return buildRadii(
			config.initialSearchRadiusChunks,
			config.secondSearchRadiusChunks,
			config.searchRadiusStepChunks,
			config.maxSearchRadiusChunks
		);
	}

	public static List<Integer> buildRadii(int initialRadius, int secondRadius, int step, int maxRadius) {
		int safeInitial = Math.max(1, initialRadius);
		int safeMax = Math.max(safeInitial, maxRadius);
		int safeSecond = Math.min(safeMax, Math.max(safeInitial, secondRadius));
		int safeStep = Math.max(1, step);

		List<Integer> stages = new ArrayList<>();
		stages.add(safeInitial);
		if (safeSecond > safeInitial) {
			stages.add(safeSecond);
		}

		int current = safeSecond;
		while (current < safeMax) {
			int next = Math.min(safeMax, current + safeStep);
			if (next > current) {
				stages.add(next);
			}
			current = next;
		}
		return Collections.unmodifiableList(stages);
	}

	/**
	 * Returns true if chunk (candidateX, candidateZ) lies within Euclidean radiusChunks of (originX, originZ).
	 */
	public static boolean isWithinChunkRadius(int originChunkX, int originChunkZ, int candidateChunkX, int candidateChunkZ, int radiusChunks) {
		long dx = (long) candidateChunkX - originChunkX;
		long dz = (long) candidateChunkZ - originChunkZ;
		long r = radiusChunks;
		return dx * dx + dz * dz <= r * r;
	}

	public static long chunkDistanceSquared(int originChunkX, int originChunkZ, int candidateChunkX, int candidateChunkZ) {
		long dx = (long) candidateChunkX - originChunkX;
		long dz = (long) candidateChunkZ - originChunkZ;
		return dx * dx + dz * dz;
	}
}
