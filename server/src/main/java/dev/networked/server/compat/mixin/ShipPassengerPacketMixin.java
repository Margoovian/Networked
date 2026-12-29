package dev.networked.server.compat.mixin;

import dev.networked.server.compat.ShipPassenger;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Notes that a player who has just sent their position is in the right place on their ship.
 *
 * <p>Clients on a ship send where on the ship they are, and Sable turns that into where it is now.
 */
@Mixin(ServerGamePacketListenerImpl.class)
abstract class ShipPassengerPacketMixin {
    @Shadow
    public ServerPlayer player;

    /** Only reached once the position has been accepted. */
    @Inject(
            method = "handleMovePlayer",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerChunkCache;move(Lnet/minecraft/server/level/ServerPlayer;)V"))
    private void networked$noteNewPlace(ServerboundMovePlayerPacket packet, CallbackInfo callback) {
        if (packet.hasPosition()) {
            ((ShipPassenger) this.player).networked$isInPlace();
        }
    }
}
