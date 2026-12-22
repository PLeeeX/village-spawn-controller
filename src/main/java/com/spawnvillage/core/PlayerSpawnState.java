package com.spawnvillage.core;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.server.level.ServerPlayer;

import java.util.Objects;
import java.util.Optional;

/**
 * Persistent per-player state tracked by Village Spawn & Respawn Controller.
 * Setters return true only when a value actually changes to avoid redundant SavedData disk writes.
 */
public final class PlayerSpawnState {
	private static final class CodecHolder {
		private static final Codec<PlayerSpawnState> INSTANCE = RecordCodecBuilder.create(instance -> instance.group(
			BlockPos.CODEC.optionalFieldOf("temporary_respawn_pos").forGetter(s -> Optional.ofNullable(s.temporaryRespawnPos)),
			BlockPos.CODEC.optionalFieldOf("temporary_village_center").forGetter(s -> Optional.ofNullable(s.temporaryVillageCenter)),
			ServerPlayer.RespawnConfig.CODEC.optionalFieldOf("last_overworld_respawn_config").forGetter(s -> Optional.ofNullable(s.lastOverworldRespawnConfig)),
			GlobalPos.CODEC.optionalFieldOf("last_death_pos").forGetter(s -> Optional.ofNullable(s.lastDeathPos)),
			BlockPos.CODEC.optionalFieldOf("last_overworld_pos").forGetter(s -> Optional.ofNullable(s.lastOverworldPos))
		).apply(instance, PlayerSpawnState::fromCodec));
	}

	public static Codec<PlayerSpawnState> codec() {
		return CodecHolder.INSTANCE;
	}

	private BlockPos temporaryRespawnPos;
	private BlockPos temporaryVillageCenter;
	private ServerPlayer.RespawnConfig lastOverworldRespawnConfig;
	private GlobalPos lastDeathPos;
	private BlockPos lastOverworldPos;

	public PlayerSpawnState() {
	}

	private static PlayerSpawnState fromCodec(
		Optional<BlockPos> temporaryRespawnPos,
		Optional<BlockPos> temporaryVillageCenter,
		Optional<ServerPlayer.RespawnConfig> lastOverworldRespawnConfig,
		Optional<GlobalPos> lastDeathPos,
		Optional<BlockPos> lastOverworldPos
	) {
		PlayerSpawnState state = new PlayerSpawnState();
		state.temporaryRespawnPos = temporaryRespawnPos.orElse(null);
		state.temporaryVillageCenter = temporaryVillageCenter.orElse(null);
		state.lastOverworldRespawnConfig = lastOverworldRespawnConfig.orElse(null);
		state.lastDeathPos = lastDeathPos.orElse(null);
		state.lastOverworldPos = lastOverworldPos.orElse(null);
		return state;
	}

	public BlockPos getTemporaryRespawnPos() {
		return temporaryRespawnPos;
	}

	public BlockPos getTemporaryVillageCenter() {
		return temporaryVillageCenter;
	}

	public boolean setTemporaryRespawn(BlockPos safePos, BlockPos villageCenter) {
		BlockPos nextSafe = safePos == null ? null : safePos.immutable();
		BlockPos nextCenter = villageCenter == null ? null : villageCenter.immutable();
		if (Objects.equals(this.temporaryRespawnPos, nextSafe) && Objects.equals(this.temporaryVillageCenter, nextCenter)) {
			return false;
		}
		this.temporaryRespawnPos = nextSafe;
		this.temporaryVillageCenter = nextCenter;
		return true;
	}

	public ServerPlayer.RespawnConfig getLastOverworldRespawnConfig() {
		return lastOverworldRespawnConfig;
	}

	public boolean setLastOverworldRespawnConfig(ServerPlayer.RespawnConfig config) {
		if (Objects.equals(this.lastOverworldRespawnConfig, config)) {
			return false;
		}
		this.lastOverworldRespawnConfig = config;
		return true;
	}

	public GlobalPos getLastDeathPos() {
		return lastDeathPos;
	}

	public boolean setLastDeathPos(GlobalPos deathPos) {
		if (Objects.equals(this.lastDeathPos, deathPos)) {
			return false;
		}
		this.lastDeathPos = deathPos;
		return true;
	}

	public BlockPos getLastOverworldPos() {
		return lastOverworldPos;
	}

	public boolean setLastOverworldPos(BlockPos overworldPos) {
		BlockPos next = overworldPos == null ? null : overworldPos.immutable();
		if (Objects.equals(this.lastOverworldPos, next)) {
			return false;
		}
		this.lastOverworldPos = next;
		return true;
	}
}
