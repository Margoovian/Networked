package dev.networked.server.mixin;

import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Opens up what the server and the client are still waiting to hear from each other. */
@Mixin(ServerGamePacketListenerImpl.class)
public interface ServerGamePacketListenerImplAccessor {
    /** The number of the client's last block action, or -1 if the client has been told that it was handled. */
    @Accessor("ackBlockChangesUpTo")
    int networked$getAck();

    @Accessor("ackBlockChangesUpTo")
    void networked$setAck(int sequence);

    /** Where the server has put the player, until the client confirms it. */
    @Nullable
    @Accessor("awaitingPositionFromClient")
    Vec3 networked$getAwaitedPosition();
}
