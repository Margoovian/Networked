package dev.networked.server.mixin;

import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import net.minecraft.server.level.ChunkMap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Opens up the entities that the server tracks for its players. */
@Mixin(ChunkMap.class)
public interface ChunkMapAccessor {
    /** Entity ids to {@link TrackedEntityAccessor}s. */
    @Accessor("entityMap")
    Int2ObjectMap<?> networked$getEntityMap();
}
