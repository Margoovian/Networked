package dev.networked.server.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.networked.server.lane.PlayerLane;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Lets the player lane know which player sent the packet that is being handled. */
@Mixin(Connection.class)
abstract class ConnectionMixin {
    /** Every packet comes through here on its network thread, whichever mod it belongs to. */
    @WrapOperation(
            method = "channelRead0(Lio/netty/channel/ChannelHandlerContext;Lnet/minecraft/network/protocol/Packet;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/network/Connection;genericsFtw(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketListener;)V"))
    private void networked$rememberSender(Packet<?> packet, PacketListener listener, Operation<Void> handle) {
        if (listener instanceof ServerGamePacketListenerImpl sender) {
            PlayerLane.handling(sender, packet, () -> handle.call(packet, listener));
        } else {
            handle.call(packet, listener);
        }
    }
}
