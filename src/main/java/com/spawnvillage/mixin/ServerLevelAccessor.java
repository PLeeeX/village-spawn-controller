package com.spawnvillage.mixin;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.entity.PersistentEntitySectionManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Exposes ServerLevel.entityManager directly across Minecraft 26.1+ (including 26.3 where getEntityManager() does not exist).
 */
@Mixin(ServerLevel.class)
public interface ServerLevelAccessor {
	@Accessor("entityManager")
	PersistentEntitySectionManager<Entity> spawnvillage$getEntityManager();
}
