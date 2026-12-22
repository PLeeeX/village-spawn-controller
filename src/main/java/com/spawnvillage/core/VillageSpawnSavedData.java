package com.spawnvillage.core;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import com.spawnvillage.SpawnVillageMod;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * World-level persistent storage for initial village spawn coordinates and per-player temporary respawn state.
 */
public final class VillageSpawnSavedData extends SavedData {
	public static final Identifier DATA_ID = Identifier.fromNamespaceAndPath(SpawnVillageMod.MOD_ID, "village_spawn_data");

	public static final Codec<VillageSpawnSavedData> CODEC = RecordCodecBuilder.create(instance -> instance.group(
		BlockPos.CODEC.optionalFieldOf("initial_world_spawn_pos").forGetter(d -> Optional.ofNullable(d.initialWorldSpawnPos)),
		BlockPos.CODEC.optionalFieldOf("initial_world_village_center").forGetter(d -> Optional.ofNullable(d.initialWorldVillageCenter)),
		Codec.INT.optionalFieldOf("initial_search_radius_used", 0).forGetter(d -> d.initialSearchRadiusUsed),
		Codec.BOOL.optionalFieldOf("initial_spawn_resolved", false).forGetter(d -> d.initialSpawnResolved),
		Codec.unboundedMap(UUIDUtil.STRING_CODEC, PlayerSpawnState.codec())
			.optionalFieldOf("players", Map.of())
			.forGetter(d -> d.players)
	).apply(instance, VillageSpawnSavedData::fromCodec));

	public static final SavedDataType<VillageSpawnSavedData> TYPE = new SavedDataType<>(
		DATA_ID,
		VillageSpawnSavedData::new,
		CODEC,
		DataFixTypes.SAVED_DATA_COMMAND_STORAGE
	);

	private BlockPos initialWorldSpawnPos;
	private BlockPos initialWorldVillageCenter;
	private int initialSearchRadiusUsed;
	private boolean initialSpawnResolved;
	private final Map<UUID, PlayerSpawnState> players = new HashMap<>();

	public VillageSpawnSavedData() {
	}

	private static VillageSpawnSavedData fromCodec(
		Optional<BlockPos> initialWorldSpawnPos,
		Optional<BlockPos> initialWorldVillageCenter,
		int initialSearchRadiusUsed,
		boolean initialSpawnResolved,
		Map<UUID, PlayerSpawnState> players
	) {
		VillageSpawnSavedData data = new VillageSpawnSavedData();
		data.initialWorldSpawnPos = initialWorldSpawnPos.orElse(null);
		data.initialWorldVillageCenter = initialWorldVillageCenter.orElse(null);
		data.initialSearchRadiusUsed = initialSearchRadiusUsed;
		data.initialSpawnResolved = initialSpawnResolved;
		if (players != null) {
			data.players.putAll(players);
		}
		return data;
	}

	public static VillageSpawnSavedData get(MinecraftServer server) {
		if (server == null) {
			return null;
		}
		ServerLevel overworld = server.overworld();
		if (overworld == null) {
			return null;
		}
		return get(overworld);
	}

	public static VillageSpawnSavedData get(ServerLevel overworld) {
		if (overworld == null) {
			return null;
		}
		return overworld.getDataStorage().computeIfAbsent(TYPE);
	}

	public BlockPos getInitialWorldSpawnPos() {
		return initialWorldSpawnPos;
	}

	public BlockPos getInitialWorldVillageCenter() {
		return initialWorldVillageCenter;
	}

	public int getInitialSearchRadiusUsed() {
		return initialSearchRadiusUsed;
	}

	public boolean isInitialSpawnResolved() {
		return initialSpawnResolved;
	}

	public void recordInitialWorldSpawn(BlockPos safePos, BlockPos villageCenter, int radiusUsed) {
		this.initialWorldSpawnPos = safePos == null ? null : safePos.immutable();
		this.initialWorldVillageCenter = villageCenter == null ? null : villageCenter.immutable();
		this.initialSearchRadiusUsed = radiusUsed;
		this.initialSpawnResolved = true;
		setDirty();
	}

	public PlayerSpawnState getOrCreatePlayerState(UUID playerId) {
		return players.computeIfAbsent(playerId, id -> {
			setDirty();
			return new PlayerSpawnState();
		});
	}

	public PlayerSpawnState getPlayerState(UUID playerId) {
		return players.get(playerId);
	}

	public void markModified() {
		setDirty();
	}
}
