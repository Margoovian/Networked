package dev.networked.server.mixin;

import dev.networked.server.lane.PlayerLane;
import net.minecraft.network.PacketProcessor;
import net.neoforged.neoforge.network.handling.QueuedPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/** Hands the packets that are queued for the server thread to the player lane. The client has such a queue too. */
@Mixin(PacketProcessor.class)
abstract class PacketProcessorMixin {
    /** One of the two methods is for packets, and the other for what mods do about their own. */
    @ModifyArg(
            method = {
                "scheduleIfPossible(Lnet/minecraft/network/PacketListener;Lnet/minecraft/network/protocol/Packet;)V",
                "scheduleIfPossible(Ljava/lang/Runnable;)V"
            },
            at = @At(value = "INVOKE", target = "Ljava/util/Queue;add(Ljava/lang/Object;)Z"))
    private Object networked$useLane(Object packet) {
        return PlayerLane.wrap((QueuedPacket) packet);
    }
}
