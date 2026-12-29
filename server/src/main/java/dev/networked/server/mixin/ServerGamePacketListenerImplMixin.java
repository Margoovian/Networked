package dev.networked.server.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.networked.server.RateLimiter;
import dev.networked.server.ServerConfig;
import dev.networked.server.clock.Timestamped;
import dev.networked.server.lane.PlayerLane;
import dev.networked.server.lane.PlayerTicks;
import dev.networked.server.lane.Sight;
import dev.networked.server.lane.TickDebt;
import dev.networked.server.mining.DigTimer;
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

/** Counts the ticks a player is owed, updates their view less often, and notes when their digging packets arrive. */
@Mixin(ServerGamePacketListenerImpl.class)
abstract class ServerGamePacketListenerImplMixin implements PlayerTicks.Owner {
    @Shadow
    public ServerPlayer player;

    @Unique
    private final TickDebt networked$debt = new TickDebt();

    @Unique
    private final RateLimiter networked$resultsLimiter = new RateLimiter(PlayerLane.RESULTS_AT_ONCE, PlayerLane.RESULTS_PER_SECOND, System.nanoTime());

    @Unique
    private final Sight networked$sight = new Sight();

    @Override
    public TickDebt networked$debt() {
        return this.networked$debt;
    }

    @Override
    public RateLimiter networked$resultsLimiter() {
        return this.networked$resultsLimiter;
    }

    @Inject(method = "tick", at = @At("HEAD"))
    private void networked$onTick(CallbackInfo callback) {
        if (PlayerTicks.isExtra()) {
            return;
        }

        PlayerTicks.onTick((ServerGamePacketListenerImpl) (Object) this);

        if (this.networked$sight.onTick()) {
            this.player.serverLevel().getChunkSource().move(this.player);
        }
    }

    @WrapOperation(
            method = {"handleMovePlayer", "handleMoveVehicle"},
            at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerChunkCache;move(Lnet/minecraft/server/level/ServerPlayer;)V"))
    private void networked$lookOncePerTick(ServerChunkCache chunks, ServerPlayer player, Operation<Void> look) {
        long section = SectionPos.asLong(player.blockPosition());

        if (!ServerConfig.CHEAP_MOVEMENT.get() || this.networked$sight.onMove(section)) {
            look.call(chunks, player);
        }
    }

    /**
     * Runs twice per packet: first on the network thread as soon as it arrives, then on the server thread once the
     * tick loop gets to it. Only the first run counts.
     */
    @Inject(method = "handlePlayerAction", at = @At("HEAD"))
    private void networked$recordArrival(ServerboundPlayerActionPacket packet, CallbackInfo callback) {
        ((Timestamped) packet).networked$markArrival(System.nanoTime());
    }

    /** Only right before digging: this packet also carries other actions, whose time must not leak into a later dig. */
    @Inject(
            method = "handlePlayerAction",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/server/level/ServerPlayerGameMode;handleBlockBreakAction(Lnet/minecraft/core/BlockPos;Lnet/minecraft/network/protocol/game/ServerboundPlayerActionPacket$Action;Lnet/minecraft/core/Direction;II)V"))
    private void networked$passArrival(ServerboundPlayerActionPacket packet, CallbackInfo callback) {
        DigTimer digTimer = (DigTimer) this.player.gameMode;
        long arrivalNanos = ((Timestamped) packet).networked$arrivalNanos();
        digTimer.networked$setPacketArrival(arrivalNanos);
    }
}
