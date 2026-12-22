package com.spawnvillage.core;

/**
 * Categorizes why a player's spawn/respawn was resolved by Village Spawn & Respawn Controller.
 */
public enum RespawnResetReason {
	INITIAL_WORLD_SPAWN("command.spawnvillage.reason.initial_world_spawn", "Initial World Spawn"),
	FIRST_PLAYER_JOIN("command.spawnvillage.reason.first_player_join", "First Player Join"),
	UNSET("command.spawnvillage.reason.unset", "Respawn Point Unset"),
	BED_DESTROYED_OR_OBSTRUCTED("command.spawnvillage.reason.bed_destroyed", "Bed Destroyed or Obstructed"),
	ANCHOR_DESTROYED_OR_UNCHARGED("command.spawnvillage.reason.anchor_destroyed", "Respawn Anchor Destroyed or Uncharged"),
	CROSS_DIMENSION_UNSET("command.spawnvillage.reason.cross_dimension_unset", "Cross-Dimension Death (Respawn Unset)"),
	CROSS_DIMENSION_ANCHOR_MISSING("command.spawnvillage.reason.cross_dimension_anchor_missing", "Cross-Dimension Death (Anchor Missing/Uncharged)"),
	CROSS_DIMENSION_BED_MISSING("command.spawnvillage.reason.cross_dimension_bed_missing", "Cross-Dimension Death (Bed Destroyed/Obstructed)"),
	CROSS_DIMENSION_VALID_OVERWORLD("command.spawnvillage.reason.cross_dimension_valid_overworld", "Cross-Dimension Death (Valid Overworld Respawn Used)"),
	VALID_VANILLA_RESPAWN("command.spawnvillage.reason.valid_vanilla_respawn", "Valid Vanilla Respawn Used"),
	NONE("command.spawnvillage.reason.none", "No Spawn Event Recorded Yet");

	private final String translationKey;
	private final String fallbackText;

	RespawnResetReason(String translationKey, String fallbackText) {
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
