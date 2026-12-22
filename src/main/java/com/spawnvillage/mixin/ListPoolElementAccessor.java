package com.spawnvillage.mixin;

import net.minecraft.world.level.levelgen.structure.pools.ListPoolElement;
import net.minecraft.world.level.levelgen.structure.pools.StructurePoolElement;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.List;

/**
 * Exposes child elements of ListPoolElement for recursive abandoned village detection.
 */
@Mixin(ListPoolElement.class)
public interface ListPoolElementAccessor {
	@Accessor("elements")
	List<StructurePoolElement> spawnvillage$getElements();
}
