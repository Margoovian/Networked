package dev.bcp.server.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.bcp.server.ServerConfig;
import dev.bcp.server.clock.Timestamped;
import dev.bcp.server.lane.PlayerTicks;
import dev.bcp.server.lane.Sight;
import dev.bcp.server.lane.TickDebt;
import dev.bcp.server.mining.DigTimer;
import net.minecraft.core.SectionPos;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerGamePacketListenerImpl.class)
abstract class ServerGamePacketListenerImplMixin implements PlayerTicks.Owner {
    @Shadow
    public ServerPlayer player;

    @Unique
    private final TickDebt bcp$debt = new TickDebt();

    @Unique
    private final Sight bcp$sight = new Sight();

    @Override
    public TickDebt bcp$debt() {
        return this.bcp$debt;
    }

    @Inject(method = "tick", at = @At("HEAD"))
    private void bcp$onTick(CallbackInfo ci) {
        if (PlayerTicks.isExtra()) {
            return;
        }
        PlayerTicks.onTick((ServerGamePacketListenerImpl) (Object) this);
        if (this.bcp$sight.onTick()) {
            this.player.serverLevel().getChunkSource().move(this.player);
        }
    }

    @WrapOperation(
            method = {"handleMovePlayer", "handleMoveVehicle"},
            at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerChunkCache;move(Lnet/minecraft/server/level/ServerPlayer;)V"))
    private void bcp$lookOncePerTick(ServerChunkCache chunks, ServerPlayer player, Operation<Void> look) {
        if (!ServerConfig.CHEAP_MOVEMENT.get() || this.bcp$sight.onMove(SectionPos.asLong(player.blockPosition()))) {
            look.call(chunks, player);
        }
    }

    /**
     * Runs twice per packet: first on the network thread as soon as it arrives, then on the server thread once the
     * tick loop gets to it. Only the first run counts.
     */
    @Inject(method = "handlePlayerAction", at = @At("HEAD"))
    private void bcp$recordArrival(ServerboundPlayerActionPacket packet, CallbackInfo ci) {
        ((Timestamped) packet).bcp$markArrival(System.nanoTime());
    }

    /** Only right before digging: this packet also carries other actions, whose time must not leak into a later dig. */
    @Inject(
            method = "handlePlayerAction",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/server/level/ServerPlayerGameMode;handleBlockBreakAction(Lnet/minecraft/core/BlockPos;Lnet/minecraft/network/protocol/game/ServerboundPlayerActionPacket$Action;Lnet/minecraft/core/Direction;II)V"))
    private void bcp$passArrival(ServerboundPlayerActionPacket packet, CallbackInfo ci) {
        ((DigTimer) this.player.gameMode).bcp$setPacketArrival(((Timestamped) packet).bcp$arrivalNanos());
    }
}
