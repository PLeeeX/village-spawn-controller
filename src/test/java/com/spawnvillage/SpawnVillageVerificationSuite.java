package com.spawnvillage;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.tree.CommandNode;
import com.spawnvillage.command.SpawnVillageCommands;
import com.spawnvillage.config.ConfigOperationResult;
import com.spawnvillage.config.ConfigValidator;
import com.spawnvillage.config.FallbackMode;
import com.spawnvillage.config.RespawnLocationMode;
import com.spawnvillage.config.SpawnVillageConfig;
import com.spawnvillage.config.SpawnVillageConfigManager;
import com.spawnvillage.core.AbandonedVillageDetector;
import com.spawnvillage.core.PlayerSpawnState;
import com.spawnvillage.core.VillageLocatorService;
import com.spawnvillage.core.VillageSearchStagePlanner;
import com.spawnvillage.core.VillageSurvivalChecker;
import net.minecraft.SharedConstants;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.permissions.PermissionProviderCheck;
import net.minecraft.server.permissions.PermissionSet;
import net.minecraft.world.level.ChunkPos;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Automated verification suite executed during Gradle `check` / `build`.
 */
public final class SpawnVillageVerificationSuite {
	private static int passed = 0;

	public static void main(String[] args) throws Exception {
		testStagedSearchPlanner();
		testMsptBudgetGuards();
		testAbandonedVillageDetection();
		testAbandonedChunkCacheAndDirtyTracking();
		testSurvivalCriteriaThresholds();
		testConfigValidationAndLegacyMigration();
		testCommandRegistrationTree();
		System.out.println("[SpawnVillageVerificationSuite] ALL " + passed + " ASSERTIONS PASSED.");
	}

	private static void testAbandonedChunkCacheAndDirtyTracking() {
		// Option 4a: Abandoned chunk cache
		VillageLocatorService.clearAbandonedCache();
		assertEquals(0, VillageLocatorService.getAbandonedCacheSize(), "Abandoned cache starts empty");
		long packed1 = ChunkPos.pack(10, -25);
		long packed2 = ChunkPos.pack(-100, 200);
		assertFalse(VillageLocatorService.isCachedAbandonedChunk(packed1), "Uncached chunk returns false");
		VillageLocatorService.markChunkAbandoned(packed1);
		assertTrue(VillageLocatorService.isCachedAbandonedChunk(packed1), "Cached abandoned chunk returns true");
		assertFalse(VillageLocatorService.isCachedAbandonedChunk(packed2), "Other chunk still false");
		assertEquals(1, VillageLocatorService.getAbandonedCacheSize(), "Cache size == 1");
		VillageLocatorService.clearAbandonedCache();
		assertEquals(0, VillageLocatorService.getAbandonedCacheSize(), "Cache cleared cleanly");
		assertFalse(VillageLocatorService.isCachedAbandonedChunk(packed1), "Cleared chunk returns false");

		// Option 4b: PlayerSpawnState conditional dirty tracking
		PlayerSpawnState state = new PlayerSpawnState();
		BlockPos posA = new BlockPos(100, 64, -200);
		BlockPos posB = new BlockPos(110, 65, -210);
		assertTrue(state.setLastOverworldPos(posA), "First setLastOverworldPos reports changed");
		assertFalse(state.setLastOverworldPos(new BlockPos(100, 64, -200)), "Identical setLastOverworldPos reports unchanged");
		assertTrue(state.setLastOverworldPos(posB), "Different setLastOverworldPos reports changed");

		assertTrue(state.setTemporaryRespawn(posA, posB), "First setTemporaryRespawn reports changed");
		assertFalse(state.setTemporaryRespawn(new BlockPos(100, 64, -200), new BlockPos(110, 65, -210)), "Identical setTemporaryRespawn reports unchanged");
		assertTrue(state.setTemporaryRespawn(posB, posB), "Different setTemporaryRespawn reports changed");

		assertFalse(state.setLastDeathPos(null), "Setting null lastDeathPos when already null reports unchanged");
		assertFalse(state.setLastOverworldRespawnConfig(null), "Setting null respawnConfig when already null reports unchanged");
	}

	private static void testCommandRegistrationTree() {
		SharedConstants.tryDetectVersion();
		Bootstrap.bootStrap();
		CommandDispatcher<CommandSourceStack> dispatcher = new CommandDispatcher<>();
		SpawnVillageCommands.registerCommands(dispatcher, null, Commands.CommandSelection.INTEGRATED);

		CommandNode<CommandSourceStack> root = dispatcher.getRoot().getChild("spawnvillage");
		assertTrue(root != null, "/spawnvillage root command node must be registered");
		CommandNode<CommandSourceStack> debugNode = root.getChild("debug");
		assertTrue(debugNode != null, "/spawnvillage debug node must be registered");
		CommandNode<CommandSourceStack> statusNode = debugNode.getChild("status");
		assertTrue(statusNode != null && statusNode.getCommand() != null, "/spawnvillage debug status executable node must be registered");
		CommandNode<CommandSourceStack> configNode = root.getChild("config");
		assertTrue(configNode != null, "/spawnvillage config node must be registered");
		CommandNode<CommandSourceStack> reloadNode = configNode.getChild("reload");
		assertTrue(reloadNode != null && reloadNode.getCommand() != null, "/spawnvillage config reload executable node must be registered");

		// Verify OP permission predicate behavior (non-OP denied, OP allowed, null denied)
		assertFalse(SpawnVillageCommands.hasOperatorPermission((CommandSourceStack) null), "Null command source must be denied");
		assertFalse(SpawnVillageCommands.hasOperatorPermission((PermissionSet) null), "Null permission set must be denied");
		assertFalse(SpawnVillageCommands.hasOperatorPermission(PermissionSet.NO_PERMISSIONS), "Non-OP (cheats disabled) must be denied /spawnvillage");
		assertTrue(SpawnVillageCommands.hasOperatorPermission(PermissionSet.ALL_PERMISSIONS), "OP (gamemaster+) must be allowed /spawnvillage");
		assertTrue(root.getRequirement() instanceof PermissionProviderCheck<?>, "Brigadier requirement must be vanilla PermissionProviderCheck for MC 26.4.1+ CommandBox");
		PermissionProviderCheck<?> providerCheck = (PermissionProviderCheck<?>) root.getRequirement();
		assertFalse(providerCheck.test(() -> PermissionSet.NO_PERMISSIONS), "PermissionProviderCheck must deny non-OP");
		assertTrue(providerCheck.test(() -> PermissionSet.ALL_PERMISSIONS), "PermissionProviderCheck must allow OP");
	}

	private static void testStagedSearchPlanner() {
		SpawnVillageConfig defaults = new SpawnVillageConfig();
		List<Integer> stages = VillageSearchStagePlanner.buildRadii(defaults);
		// Default: 12, then 16, 17, ..., 256 -> 1 + (256 - 16 + 1) = 242 stages
		assertEquals(242, stages.size(), "Default 12->16..256 stage count must be 242");
		assertEquals(12, stages.get(0), "First stage must be 12");
		assertEquals(16, stages.get(1), "Second stage must be 16");
		assertEquals(17, stages.get(2), "Third stage must be 17");
		assertEquals(20, stages.get(5), "Sixth stage must be 20");
		assertEquals(64, stages.get(49), "50th stage must be 64");
		assertEquals(256, stages.get(stages.size() - 1), "Final stage must be 256");
		for (int i = 2; i < stages.size(); i++) {
			assertEquals(stages.get(i - 1) + 1, stages.get(i), "Stages from 16 to 256 must increment by 1");
		}

		// Null config fallback also defaults to 12->16..256
		List<Integer> nullStages = VillageSearchStagePlanner.buildRadii(null);
		assertEquals(stages, nullStages, "Null config fallback must match default 12->16..256 stages");

		// Legacy max=20 config produces [12, 16, 17, 18, 19, 20]
		List<Integer> legacy20 = VillageSearchStagePlanner.buildRadii(12, 16, 1, 20);
		assertEquals(List.of(12, 16, 17, 18, 19, 20), legacy20, "Legacy max=20 stages preserved");

		List<Integer> customStep = VillageSearchStagePlanner.buildRadii(10, 14, 2, 19);
		assertEquals(List.of(10, 14, 16, 18, 19), customStep, "Custom step search stages");

		List<Integer> singleStage = VillageSearchStagePlanner.buildRadii(12, 12, 1, 12);
		assertEquals(List.of(12), singleStage, "Single-stage radii when initial == second == max");

		// Distance checks (12..256 chunks)
		assertTrue(VillageSearchStagePlanner.isWithinChunkRadius(0, 0, 12, 0, 12), "Exact radius boundary (12,0) inside 12");
		assertFalse(VillageSearchStagePlanner.isWithinChunkRadius(0, 0, 12, 1, 12), "(12,1) outside Euclidean radius 12");
		assertTrue(VillageSearchStagePlanner.isWithinChunkRadius(0, 0, 12, 10, 16), "(12,10) inside Euclidean radius 16");
		assertFalse(VillageSearchStagePlanner.isWithinChunkRadius(0, 0, 12, 12, 16), "(12,12) outside radius 16");
		assertTrue(VillageSearchStagePlanner.isWithinChunkRadius(0, 0, 12, 12, 17), "(12,12) inside radius 17");
		assertTrue(VillageSearchStagePlanner.isWithinChunkRadius(0, 0, 64, 0, 64), "Exact radius boundary (64,0) inside 64");
		assertFalse(VillageSearchStagePlanner.isWithinChunkRadius(0, 0, 64, 1, 64), "(64,1) outside Euclidean radius 64");
		assertTrue(VillageSearchStagePlanner.isWithinChunkRadius(0, 0, 256, 0, 256), "Exact radius boundary (256,0) inside 256");
		assertFalse(VillageSearchStagePlanner.isWithinChunkRadius(0, 0, 256, 1, 256), "(256,1) outside Euclidean radius 256");
		assertTrue(VillageSearchStagePlanner.isWithinChunkRadius(0, 0, 181, 181, 256), "(181,181) inside Euclidean radius 256 (65522 <= 65536)");
		assertFalse(VillageSearchStagePlanner.isWithinChunkRadius(0, 0, 182, 182, 256), "(182,182) outside Euclidean radius 256 (66248 > 65536)");
	}

	private static void testMsptBudgetGuards() {
		long timeoutNanos = 1_500_000_000L; // 1500ms
		assertFalse(VillageLocatorService.isBudgetExceeded(500_000_000L, timeoutNanos, 10, 64), "Within time and candidate budgets");
		assertTrue(VillageLocatorService.isBudgetExceeded(1_500_000_000L, timeoutNanos, 10, 64), "Exact timeout budget triggers guard");
		assertTrue(VillageLocatorService.isBudgetExceeded(2_000_000_000L, timeoutNanos, 0, 64), "Exceeded timeout triggers guard");
		assertTrue(VillageLocatorService.isBudgetExceeded(10_000_000L, timeoutNanos, 64, 64), "Candidate cap triggers guard");
	}

	private static void testAbandonedVillageDetection() {
		List<String> patterns = List.of("zombie", "abandoned");

		// All 5 vanilla zombie village town centers must be excluded
		assertTrue(AbandonedVillageDetector.matchesExcludedPattern("minecraft:village/plains/zombie/town_centers/plains_fountain_01", patterns), "Plains zombie village excluded");
		assertTrue(AbandonedVillageDetector.matchesExcludedPattern("minecraft:village/desert/zombie/town_centers/desert_meeting_point_1", patterns), "Desert zombie village excluded");
		assertTrue(AbandonedVillageDetector.matchesExcludedPattern("minecraft:village/savanna/zombie/town_centers/savanna_meeting_point_2", patterns), "Savanna zombie village excluded");
		assertTrue(AbandonedVillageDetector.matchesExcludedPattern("minecraft:village/snowy/zombie/town_centers/snowy_meeting_point_1", patterns), "Snowy zombie village excluded");
		assertTrue(AbandonedVillageDetector.matchesExcludedPattern("minecraft:village/taiga/zombie/town_centers/taiga_meeting_point_1", patterns), "Taiga zombie village excluded");
		assertTrue(AbandonedVillageDetector.matchesExcludedPattern("minecraft:zombie_plains", patterns), "Zombie processor excluded");
		assertTrue(AbandonedVillageDetector.matchesExcludedPattern("custompack:abandoned_village_oak", patterns), "Custom abandoned village excluded");

		// Normal living villages must NOT be excluded
		assertFalse(AbandonedVillageDetector.matchesExcludedPattern("minecraft:village/plains/town_centers/plains_fountain_01", patterns), "Living plains village allowed");
		assertFalse(AbandonedVillageDetector.matchesExcludedPattern("minecraft:village/desert/town_centers/desert_meeting_point_1", patterns), "Living desert village allowed");
		assertFalse(AbandonedVillageDetector.matchesExcludedPattern("minecraft:village/savanna/town_centers/savanna_meeting_point_1", patterns), "Living savanna village allowed");
		assertFalse(AbandonedVillageDetector.matchesExcludedPattern("minecraft:village/snowy/town_centers/snowy_meeting_point_1", patterns), "Living snowy village allowed");
		assertFalse(AbandonedVillageDetector.matchesExcludedPattern("minecraft:village/taiga/town_centers/taiga_meeting_point_1", patterns), "Living taiga village allowed");
		assertFalse(AbandonedVillageDetector.matchesExcludedPattern("minecraft:village_plains", patterns), "Living structure key allowed");
	}

	private static void testSurvivalCriteriaThresholds() {
		assertTrue(VillageSurvivalChecker.meetsSurvivalCriteria(true, 2, 2, 2, 2), "Exact threshold (2 villagers, 2 beds) passes");
		assertTrue(VillageSurvivalChecker.meetsSurvivalCriteria(true, 5, 8, 2, 2), "Above threshold passes");
		assertFalse(VillageSurvivalChecker.meetsSurvivalCriteria(false, 5, 8, 2, 2), "Missing structure fails even with villagers/beds");
		assertFalse(VillageSurvivalChecker.meetsSurvivalCriteria(true, 1, 5, 2, 2), "Villagers < 2 fails");
		assertFalse(VillageSurvivalChecker.meetsSurvivalCriteria(true, 5, 1, 2, 2), "Beds < 2 fails");
		assertFalse(VillageSurvivalChecker.meetsSurvivalCriteria(true, 0, 0, 2, 2), "Zero villagers & beds fails");
	}

	private static void testConfigValidationAndLegacyMigration() throws Exception {
		Path tempDir = Files.createTempDirectory("spawnvillage-test");
		Path cfgPath = tempDir.resolve("spawnvillage.json");
		SpawnVillageConfigManager.setConfigPathForTests(cfgPath);

		// 1. Default creation + backup creation (new default maxSearchRadiusChunks == 256, configVersion == 4)
		ConfigOperationResult created = SpawnVillageConfigManager.loadOrCreate();
		assertTrue(created.success(), "Default config creation must succeed");
		assertTrue(Files.exists(cfgPath), "Config file must be created");
		assertTrue(Files.exists(SpawnVillageConfigManager.getBackupPath()), "Validated backup file must be created");
		SpawnVillageConfig active = SpawnVillageConfigManager.get();
		assertEquals(4, active.configVersion, "Default configVersion == 4");
		assertEquals(12, active.initialSearchRadiusChunks, "Default initialSearchRadiusChunks == 12");
		assertEquals(16, active.secondSearchRadiusChunks, "Default secondSearchRadiusChunks == 16");
		assertEquals(1, active.searchRadiusStepChunks, "Default searchRadiusStepChunks == 1");
		assertEquals(256, active.maxSearchRadiusChunks, "Default maxSearchRadiusChunks == 256");
		assertEquals(5000, active.searchTimeoutMs, "Default searchTimeoutMs == 5000");
		assertEquals(256, active.maxStructureCandidatesPerSearch, "Default maxStructureCandidatesPerSearch == 256");
		assertEquals("minecraft:village", active.targetVillageTag, "Default targetVillageTag == minecraft:village");
		assertEquals(RespawnLocationMode.RECORD_TEMPORARY, active.respawnMode, "Default respawnMode == RECORD_TEMPORARY");
		assertEquals(FallbackMode.VANILLA_WORLD_SPAWN, active.fallbackMode, "Default fallbackMode == VANILLA_WORLD_SPAWN");
		assertEquals(2, active.minSurvivingVillagers, "Default minSurvivingVillagers == 2");
		assertEquals(2, active.minSurvivingBeds, "Default minSurvivingBeds == 2");

		// 2a. Legacy v1 config migration (maxSearchRadiusChunks=20, no configVersion) -> upgrades 20 -> 256 and sets v4
		String legacyV1Json = """
			{
			  "initialSearchRadiusChunks": 12,
			  "secondSearchRadiusChunks": 16,
			  "searchRadiusStepChunks": 1,
			  "maxSearchRadiusChunks": 20,
			  "targetVillageTag": "minecraft:village",
			  "excludeAbandonedVillages": true,
			  "excludedStructurePatterns": ["zombie", "abandoned"],
			  "fallbackMode": "VANILLA_WORLD_SPAWN",
			  "safeYCorrectionEnabled": true,
			  "safeLandingSearchRadiusBlocks": 24,
			  "respawnMode": "RECORD_TEMPORARY",
			  "minSurvivingVillagers": 2,
			  "minSurvivingBeds": 2,
			  "survivalCheckSearchPaddingBlocks": 16
			}
			""";
		Files.writeString(cfgPath, legacyV1Json, StandardCharsets.UTF_8);
		ConfigOperationResult migratedV1 = SpawnVillageConfigManager.reload();
		assertTrue(migratedV1.success(), "Legacy v1 config (max=20) must migrate cleanly");
		assertEquals(256, SpawnVillageConfigManager.get().maxSearchRadiusChunks, "Legacy v1 default maxSearchRadiusChunks=20 must auto-upgrade to 256");
		assertEquals(4, SpawnVillageConfigManager.get().configVersion, "Legacy v1 config upgraded to configVersion=4");
		assertEquals(5000, SpawnVillageConfigManager.get().searchTimeoutMs, "Missing searchTimeoutMs populated with default 5000");
		assertEquals(256, SpawnVillageConfigManager.get().maxStructureCandidatesPerSearch, "Missing maxStructureCandidatesPerSearch populated with default 256");

		// 2b. Legacy v3 config migration (configVersion=3, maxSearchRadiusChunks=64) -> upgrades 64 -> 256 and sets v4
		String legacyV3Json = """
			{
			  "configVersion": 3,
			  "initialSearchRadiusChunks": 12,
			  "secondSearchRadiusChunks": 16,
			  "searchRadiusStepChunks": 1,
			  "maxSearchRadiusChunks": 64,
			  "searchTimeoutMs": 2500,
			  "maxStructureCandidatesPerSearch": 64,
			  "targetVillageTag": "minecraft:village",
			  "excludeAbandonedVillages": true,
			  "excludedStructurePatterns": ["zombie", "abandoned"],
			  "fallbackMode": "VANILLA_WORLD_SPAWN",
			  "safeYCorrectionEnabled": true,
			  "safeLandingSearchRadiusBlocks": 24,
			  "respawnMode": "RECORD_TEMPORARY",
			  "minSurvivingVillagers": 2,
			  "minSurvivingBeds": 2,
			  "survivalCheckSearchPaddingBlocks": 16
			}
			""";
		Files.writeString(cfgPath, legacyV3Json, StandardCharsets.UTF_8);
		ConfigOperationResult migratedV3 = SpawnVillageConfigManager.reload();
		assertTrue(migratedV3.success(), "Legacy v3 config (max=64) must migrate cleanly");
		assertEquals(256, SpawnVillageConfigManager.get().maxSearchRadiusChunks, "Legacy v3 default maxSearchRadiusChunks=64 must auto-upgrade to 256");
		assertEquals(5000, SpawnVillageConfigManager.get().searchTimeoutMs, "Legacy v3 default timeout upgraded to 5000");
		assertEquals(256, SpawnVillageConfigManager.get().maxStructureCandidatesPerSearch, "Legacy v3 default maxCandidates upgraded to 256");
		assertEquals(4, SpawnVillageConfigManager.get().configVersion, "Legacy v3 config upgraded to configVersion=4");

		// 2c. Explicit v4 custom radius (e.g. 128) must be preserved
		String explicitV4CustomJson = """
			{
			  "configVersion": 4,
			  "initialSearchRadiusChunks": 12,
			  "secondSearchRadiusChunks": 16,
			  "searchRadiusStepChunks": 1,
			  "maxSearchRadiusChunks": 128,
			  "searchTimeoutMs": 4000,
			  "maxStructureCandidatesPerSearch": 200,
			  "targetVillageTag": "minecraft:village",
			  "excludeAbandonedVillages": true,
			  "excludedStructurePatterns": ["zombie", "abandoned"],
			  "fallbackMode": "VANILLA_WORLD_SPAWN",
			  "safeYCorrectionEnabled": true,
			  "safeLandingSearchRadiusBlocks": 24,
			  "respawnMode": "RECORD_TEMPORARY",
			  "minSurvivingVillagers": 2,
			  "minSurvivingBeds": 2,
			  "survivalCheckSearchPaddingBlocks": 16
			}
			""";
		Files.writeString(cfgPath, explicitV4CustomJson, StandardCharsets.UTF_8);
		ConfigOperationResult v4Custom = SpawnVillageConfigManager.reload();
		assertTrue(v4Custom.success(), "Explicit v4 custom config must succeed");
		assertEquals(128, SpawnVillageConfigManager.get().maxSearchRadiusChunks, "Explicit v4 maxSearchRadiusChunks=128 must be preserved");

		// 3. Valid 256-chunk edit & reload
		String valid256Json = """
			{
			  "configVersion": 4,
			  "initialSearchRadiusChunks": 12,
			  "secondSearchRadiusChunks": 16,
			  "searchRadiusStepChunks": 1,
			  "maxSearchRadiusChunks": 256,
			  "searchTimeoutMs": 5000,
			  "maxStructureCandidatesPerSearch": 256,
			  "targetVillageTag": "#minecraft:village",
			  "excludeAbandonedVillages": true,
			  "excludedStructurePatterns": ["zombie", "abandoned"],
			  "fallbackMode": "NEAREST_SAFE_GROUND",
			  "safeYCorrectionEnabled": true,
			  "safeLandingSearchRadiusBlocks": 20,
			  "respawnMode": "ALWAYS_RESEARCH",
			  "minSurvivingVillagers": 3,
			  "minSurvivingBeds": 4,
			  "survivalCheckSearchPaddingBlocks": 16
			}
			""";
		Files.writeString(cfgPath, valid256Json, StandardCharsets.UTF_8);
		ConfigOperationResult reloaded = SpawnVillageConfigManager.reload();
		assertTrue(reloaded.success(), "Valid 256-chunk config reload must succeed");
		assertEquals(256, SpawnVillageConfigManager.get().maxSearchRadiusChunks, "Reloaded maxSearchRadiusChunks == 256");
		assertEquals(5000, SpawnVillageConfigManager.get().searchTimeoutMs, "Reloaded searchTimeoutMs == 5000");
		assertEquals(256, SpawnVillageConfigManager.get().maxStructureCandidatesPerSearch, "Reloaded maxStructureCandidatesPerSearch == 256");
		assertEquals("minecraft:village", SpawnVillageConfigManager.get().targetVillageTag, "Leading '#' normalized");
		assertEquals(RespawnLocationMode.ALWAYS_RESEARCH, SpawnVillageConfigManager.get().respawnMode, "Reloaded respawnMode");

		// 4. Invalid config must be rejected and retain previous valid active config
		String invalidJson = """
			{
			  "configVersion": 4,
			  "initialSearchRadiusChunks": 25,
			  "secondSearchRadiusChunks": 16,
			  "searchRadiusStepChunks": 1,
			  "maxSearchRadiusChunks": 256,
			  "searchTimeoutMs": 5000,
			  "maxStructureCandidatesPerSearch": 256,
			  "targetVillageTag": "minecraft:village",
			  "excludeAbandonedVillages": true,
			  "excludedStructurePatterns": ["zombie"],
			  "fallbackMode": "VANILLA_WORLD_SPAWN",
			  "safeYCorrectionEnabled": true,
			  "safeLandingSearchRadiusBlocks": 24,
			  "respawnMode": "RECORD_TEMPORARY",
			  "minSurvivingVillagers": 2,
			  "minSurvivingBeds": 2,
			  "survivalCheckSearchPaddingBlocks": 16
			}
			""";
		Files.writeString(cfgPath, invalidJson, StandardCharsets.UTF_8);
		ConfigOperationResult rejected = SpawnVillageConfigManager.reload();
		assertFalse(rejected.success(), "Invalid radii order must be rejected");
		assertEquals(RespawnLocationMode.ALWAYS_RESEARCH, SpawnVillageConfigManager.get().respawnMode, "Previous valid config retained on rejection");

		// 5. Corrupt JSON on boot recovers from backup
		Files.writeString(cfgPath, "{ broken json", StandardCharsets.UTF_8);
		ConfigOperationResult recovered = SpawnVillageConfigManager.loadOrCreate();
		assertTrue(recovered.success(), "Corrupt JSON on boot should recover from validated backup");
		assertEquals(256, SpawnVillageConfigManager.get().maxSearchRadiusChunks, "Recovered config retains backup maxSearchRadiusChunks=256");

		// 6. Validator bounds (max radius up to 512, rejects >512, timeout & candidate limits)
		SpawnVillageConfig max512 = new SpawnVillageConfig();
		max512.maxSearchRadiusChunks = 512;
		assertTrue(ConfigValidator.validate(max512).valid(), "maxSearchRadiusChunks=512 accepted");

		SpawnVillageConfig tooLarge = new SpawnVillageConfig();
		tooLarge.maxSearchRadiusChunks = 513;
		assertFalse(ConfigValidator.validate(tooLarge).valid(), "maxSearchRadiusChunks=513 rejected");

		SpawnVillageConfig badTimeout = new SpawnVillageConfig();
		badTimeout.searchTimeoutMs = 50;
		assertFalse(ConfigValidator.validate(badTimeout).valid(), "searchTimeoutMs < 100 rejected");

		SpawnVillageConfig badCandidates = new SpawnVillageConfig();
		badCandidates.maxStructureCandidatesPerSearch = 2;
		assertFalse(ConfigValidator.validate(badCandidates).valid(), "maxStructureCandidatesPerSearch < 4 rejected");

		SpawnVillageConfig badTag = new SpawnVillageConfig();
		badTag.targetVillageTag = "INVALID TAG WITH SPACES";
		assertFalse(ConfigValidator.validate(badTag).valid(), "Invalid resource tag rejected");

		SpawnVillageConfig badThreshold = new SpawnVillageConfig();
		badThreshold.minSurvivingVillagers = -1;
		assertFalse(ConfigValidator.validate(badThreshold).valid(), "Negative villager threshold rejected");

		// Cleanup temp directory
		Files.deleteIfExists(SpawnVillageConfigManager.getBackupPath());
		Files.deleteIfExists(cfgPath);
		Files.deleteIfExists(tempDir);
	}

	private static void assertTrue(boolean condition, String message) {
		if (!condition) {
			throw new AssertionError("Assertion failed: " + message);
		}
		passed++;
	}

	private static void assertFalse(boolean condition, String message) {
		if (condition) {
			throw new AssertionError("Assertion failed (expected false): " + message);
		}
		passed++;
	}

	private static void assertEquals(Object expected, Object actual, String message) {
		if (expected == null ? actual != null : !expected.equals(actual)) {
			throw new AssertionError("Assertion failed: " + message + " (expected=" + expected + ", actual=" + actual + ")");
		}
		passed++;
	}
}
