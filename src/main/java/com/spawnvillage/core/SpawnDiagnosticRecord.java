package com.spawnvillage.core;

import com.spawnvillage.config.RespawnLocationMode;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;

/**
 * Immutable diagnostic record shown by /spawnvillage debug status.
 */
public record SpawnDiagnosticRecord(
	boolean hasRecord,
	BlockPos lastDeathPos,
	Identifier lastDeathDimension,
	RespawnResetReason resetReason,
	RespawnLocationMode respawnModeUsed,
	BlockPos searchOrigin,
	boolean villageFound,
	BlockPos villagePos,
	double villageDistanceBlocks,
	double villageDistanceChunks,
	int usedSearchRadiusChunks,
	int configuredMaxRadiusChunks,
	int abandonedVillagesSkipped,
	int evaluatedCandidates,
	long searchElapsedMs,
	VillageLocatorService.SearchStopReason searchStopReason,
	boolean survivalCheckRan,
	boolean survivalStructurePresent,
	int survivalVillagerCount,
	int survivalBedCount,
	boolean survivalPassed,
	boolean temporaryRespawnOverwritten,
	BlockPos activeTemporaryRespawnPos,
	boolean landingSafeSolidGround,
	boolean landingSafeAirVolume,
	boolean landingSkyVisible,
	BlockPos resolvedSpawnPos,
	boolean fallbackUsed,
	String fallbackDetail
) {
	public static SpawnDiagnosticRecord empty() {
		return new SpawnDiagnosticRecord(
			false,
			null,
			null,
			RespawnResetReason.NONE,
			RespawnLocationMode.RECORD_TEMPORARY,
			null,
			false,
			null,
			0.0D,
			0.0D,
			0,
			VillageSearchStagePlanner.DEFAULT_MAX_RADIUS,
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
			null,
			false,
			false,
			false,
			null,
			false,
			"none"
		);
	}
}
