package com.spawnvillage.core;

import com.spawnvillage.config.SpawnVillageConfig;
import com.spawnvillage.mixin.ListPoolElementAccessor;
import com.spawnvillage.mixin.SinglePoolElementAccessor;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.placement.StructurePlacement;
import net.minecraft.world.level.levelgen.structure.pools.ListPoolElement;
import net.minecraft.world.level.levelgen.structure.pools.SinglePoolElement;
import net.minecraft.world.level.levelgen.structure.pools.StructurePoolElement;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureProcessorList;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Detects abandoned (zombie) villages from structure keys and StructureStart jigsaw pieces
 * before full chunk generation is required, and extracts prioritized landing anchors in a single pass.
 */
public final class AbandonedVillageDetector {
	private static final int MAX_STREET_ANCHORS = 8;

	private AbandonedVillageDetector() {
	}

	public record VillagePieceAnalysis(boolean abandoned, List<BlockPos> landingAnchors) {
		public static VillagePieceAnalysis abandonedResult() {
			return new VillagePieceAnalysis(true, List.of());
		}
	}

	/**
	 * Single-pass inspection of a village StructureStart:
	 * 1. Short-circuits immediately if the structure key, any piece template ID, or processor list matches excluded patterns.
	 * 2. Simultaneously collects prioritized landing anchors (meeting points / town centers first, then street centers,
	 *    bounding-box center, and placement locatePos) without scanning start.getPieces() a second time.
	 */
	public static VillagePieceAnalysis analyzeVillage(
		Holder<Structure> structureHolder,
		StructureStart start,
		StructurePlacement placement,
		ChunkPos chunkPos,
		SpawnVillageConfig config
	) {
		boolean checkAbandoned = config != null && config.excludeAbandonedVillages;
		List<String> normalizedPatterns = checkAbandoned ? normalizePatterns(config.excludedStructurePatterns) : List.of();

		if (checkAbandoned && !normalizedPatterns.isEmpty() && structureHolder != null) {
			Optional<ResourceKey<Structure>> keyOpt = structureHolder.unwrapKey();
			if (keyOpt.isPresent() && matchesPreNormalizedPatterns(keyOpt.get().identifier().toString(), normalizedPatterns)) {
				return VillagePieceAnalysis.abandonedResult();
			}
		}

		List<BlockPos> anchors = new ArrayList<>();
		List<BlockPos> streets = new ArrayList<>();
		if (start != null) {
			List<StructurePiece> pieces = start.getPieces();
			for (int i = 0; i < pieces.size(); i++) {
				StructurePiece piece = pieces.get(i);
				BlockPos pieceCenter = piece.getBoundingBox().getCenter();
				if (i == 0) {
					anchors.add(pieceCenter);
				}

				if (piece instanceof PoolElementStructurePiece poolPiece) {
					StructurePoolElement element = poolPiece.getElement();
					if (checkAbandoned && !normalizedPatterns.isEmpty() && isPoolElementAbandonedNormalized(element, normalizedPatterns)) {
						return VillagePieceAnalysis.abandonedResult();
					}
					if (element instanceof SinglePoolElement single) {
						Optional<Identifier> templateId = ((SinglePoolElementAccessor) single).spawnvillage$getTemplate().left();
						if (templateId.isPresent()) {
							String path = templateId.get().getPath().toLowerCase(Locale.ROOT);
							if (path.contains("town_centers") || path.contains("meeting_point")) {
								if (!anchors.contains(pieceCenter)) {
									anchors.add(0, pieceCenter);
								}
							} else if (path.contains("/streets/")) {
								if (streets.size() < MAX_STREET_ANCHORS) {
									streets.add(pieceCenter);
								}
							}
						}
					}
				}
			}

			anchors.addAll(streets);
			BlockPos bboxCenter = start.getBoundingBox().getCenter();
			if (!anchors.contains(bboxCenter)) {
				anchors.add(bboxCenter);
			}
		}

		if (placement != null && chunkPos != null) {
			BlockPos locatePos = placement.getLocatePos(chunkPos);
			if (!anchors.contains(locatePos)) {
				anchors.add(locatePos);
			}
		}
		return new VillagePieceAnalysis(false, anchors);
	}

	public static boolean isAbandonedOrExcluded(
		Holder<Structure> structureHolder,
		StructureStart start,
		SpawnVillageConfig config
	) {
		if (config == null || !config.excludeAbandonedVillages) {
			return false;
		}
		List<String> normalizedPatterns = normalizePatterns(config.excludedStructurePatterns);
		if (normalizedPatterns.isEmpty()) {
			return false;
		}

		// 1. Check structure registry identifier (covers datapack zombie/abandoned village structures)
		if (structureHolder != null) {
			Optional<ResourceKey<Structure>> keyOpt = structureHolder.unwrapKey();
			if (keyOpt.isPresent() && matchesPreNormalizedPatterns(keyOpt.get().identifier().toString(), normalizedPatterns)) {
				return true;
			}
		}

		// 2. Inspect generated Jigsaw pieces (vanilla zombie villages use village/<biome>/zombie/... templates)
		if (start != null) {
			for (StructurePiece piece : start.getPieces()) {
				if (piece instanceof PoolElementStructurePiece poolPiece) {
					if (isPoolElementAbandonedNormalized(poolPiece.getElement(), normalizedPatterns)) {
						return true;
					}
				}
			}
		}
		return false;
	}

	private static boolean isPoolElementAbandonedNormalized(StructurePoolElement element, List<String> normalizedPatterns) {
		if (element == null) {
			return false;
		}
		if (element instanceof SinglePoolElement single) {
			SinglePoolElementAccessor accessor = (SinglePoolElementAccessor) single;
			Optional<Identifier> templateId = accessor.spawnvillage$getTemplate().left();
			if (templateId.isPresent() && matchesPreNormalizedPatterns(templateId.get().toString(), normalizedPatterns)) {
				return true;
			}
			Holder<StructureProcessorList> processors = accessor.spawnvillage$getProcessors();
			if (processors != null) {
				Optional<ResourceKey<StructureProcessorList>> procKey = processors.unwrapKey();
				if (procKey.isPresent() && matchesPreNormalizedPatterns(procKey.get().identifier().toString(), normalizedPatterns)) {
					return true;
				}
			}
			return false;
		}
		if (element instanceof ListPoolElement listElement) {
			ListPoolElementAccessor accessor = (ListPoolElementAccessor) listElement;
			for (StructurePoolElement child : accessor.spawnvillage$getElements()) {
				if (isPoolElementAbandonedNormalized(child, normalizedPatterns)) {
					return true;
				}
			}
		}
		return false;
	}

	private static List<String> normalizePatterns(List<String> patterns) {
		if (patterns == null || patterns.isEmpty()) {
			return List.of();
		}
		boolean allNormalized = true;
		for (int i = 0; i < patterns.size(); i++) {
			String p = patterns.get(i);
			if (p == null || p.isBlank() || !p.equals(p.toLowerCase(Locale.ROOT))) {
				allNormalized = false;
				break;
			}
		}
		if (allNormalized) {
			return patterns;
		}
		List<String> out = new ArrayList<>(patterns.size());
		for (String p : patterns) {
			if (p != null && !p.isBlank()) {
				out.add(p.toLowerCase(Locale.ROOT));
			}
		}
		return out;
	}

	/**
	 * Pure pattern matcher for structure/template/processor identifiers (case-insensitive).
	 */
	public static boolean matchesExcludedPattern(String identifierString, List<String> excludedPatterns) {
		if (identifierString == null || identifierString.isBlank() || excludedPatterns == null || excludedPatterns.isEmpty()) {
			return false;
		}
		return matchesPreNormalizedPatterns(identifierString, normalizePatterns(excludedPatterns));
	}

	private static boolean matchesPreNormalizedPatterns(String identifierString, List<String> normalizedLowerPatterns) {
		if (identifierString == null || identifierString.isBlank() || normalizedLowerPatterns.isEmpty()) {
			return false;
		}
		String lower = identifierString.toLowerCase(Locale.ROOT);
		for (int i = 0; i < normalizedLowerPatterns.size(); i++) {
			if (lower.contains(normalizedLowerPatterns.get(i))) {
				return true;
			}
		}
		return false;
	}
}
