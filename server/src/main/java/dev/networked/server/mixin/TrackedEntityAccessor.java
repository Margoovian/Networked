package dev.networked.server.mixin;

import java.util.Set;
import net.minecraft.server.level.ServerEntity;
import net.minecraft.server.network.ServerPlayerConnection;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Opens up an entity that the server tracks: the part that sends its changes to players, and who those players are. */
@Mixin(targets = "net.minecraft.server.level.ChunkMap$TrackedEntity")
public interface TrackedEntityAccessor {
    @Accessor("serverEntity")
    ServerEntity networked$getServerEntity();

    @Accessor("entity")
    Entity networked$getEntity();

    @Accessor("seenBy")
    Set<ServerPlayerConnection> networked$getSeenBy();
}
