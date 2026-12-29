package dev.networked.server.mixin;

import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The number of the client's last block action, or -1 if the client has been told that it was handled. */
@Mixin(ServerGamePacketListenerImpl.class)
public interface ServerGamePacketListenerImplAccessor {
    @Accessor("ackBlockChangesUpTo")
    int networked$getAck();

    @Accessor("ackBlockChangesUpTo")
    void networked$setAck(int sequence);
}
