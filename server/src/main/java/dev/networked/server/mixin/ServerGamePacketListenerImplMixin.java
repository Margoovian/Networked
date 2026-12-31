package dev.networked.server.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.networked.server.RateLimiter;
import dev.networked.server.ServerConfig;
import dev.networked.server.clock.Timestamped;
import dev.networked.server.lane.Arrival;
import dev.networked.server.lane.ChunksAhead;
import dev.networked.server.lane.HeldPackets;
import dev.networked.server.lane.MoveAllowance;
import dev.networked.server.lane.PlayerLane;
import dev.networked.server.lane.PlayerTicks;
import dev.networked.server.lane.PlayerTime;
import dev.networked.server.lane.Sight;
import dev.networked.server.lane.TickDebt;
import dev.networked.server.mining.DigTimer;
import net.minecraft.core.SectionPos;
import net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket;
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

/**
 * Counts the ticks a player is owed, updates their view less often, allows for the way they made during a freeze, and notes
 * when their digging packets arrive.
 */
@Mixin(ServerGamePacketListenerImpl.class)
abstract class ServerGamePacketListenerImplMixin implements PlayerTicks.Owner {
    @Shadow
    public ServerPlayer player;

    @Shadow
    private boolean clientIsFloating;

    @Shadow
    private boolean clientVehicleIsFloating;

    @Shadow
    public abstract void resetPosition();

    @Unique
    private final HeldPackets networked$heldPackets = new HeldPackets();

    @Unique
    private final Arrival networked$arrival = new Arrival();

    @Unique
    private final ChunksAhead networked$chunksAhead = new ChunksAhead();

    @Unique
    private final TickDebt networked$debt = new TickDebt();

    @Unique
    private final RateLimiter networked$resultsLimiter = new RateLimiter(PlayerLane.RESULTS_AT_ONCE, PlayerLane.RESULTS_PER_SECOND, System.nanoTime());

    @Unique
    private final Sight networked$sight = new Sight();

    @Unique
    private final MoveAllowance networked$moveAllowance = new MoveAllowance();

    @Override
    public TickDebt networked$debt() {
        return this.networked$debt;
    }

    @Override
    public RateLimiter networked$resultsLimiter() {
        return this.networked$resultsLimiter;
    }

    @Override
    public HeldPackets networked$heldPackets() {
        return this.networked$heldPackets;
    }

    @Override
    public Arrival networked$arrival() {
        return this.networked$arrival;
    }

    @Override
    public ChunksAhead networked$chunksAhead() {
        return this.networked$chunksAhead;
    }

    @WrapWithCondition(method = "tickPlayer", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerPlayer;doTick()V"))
    private boolean networked$canTick(ServerPlayer player) {
        return this.networked$arrival.isOver(player);
    }

    @Inject(method = "tick", at = @At("HEAD"))
    private void networked$onTick(CallbackInfo callback) {
        this.networked$heldPackets.onTick();

        if (!this.networked$heldPackets.isEmpty()) {
            // Vanilla would kick a player for flying whom Networked keeps in the air.
            this.clientIsFloating = false;
            this.clientVehicleIsFloating = false;
        }

        if (PlayerTicks.isExtra()) {
            return;
        }

        PlayerTicks.onTick((ServerGamePacketListenerImpl) (Object) this);
        this.networked$moveAllowance.onVanillaTick(System.nanoTime());
        this.networked$chunksAhead.onTick(this.player);

        if (this.networked$sight.onTick()) {
            this.player.level().getChunkSource().move(this.player);
        }
    }

    @WrapOperation(
            method = {"handlePlayerPositionChange", "handleMoveVehicle"},
            at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerChunkCache;move(Lnet/minecraft/server/level/ServerPlayer;)V"))
    private void networked$lookOncePerTick(ServerChunkCache chunks, ServerPlayer player, Operation<Void> look) {
        long section = SectionPos.asLong(player.blockPosition());

        if (!ServerConfig.CHEAP_MOVEMENT.get() || this.networked$sight.onMove(section)) {
            look.call(chunks, player);
        }
    }

    /**
     * The confirmation also moves the player, and vanilla measures that way from where the player began the tick. In vanilla
     * it never comes in the same tick as the teleport. With Networked it can, and then the player would be sent back again.
     */
    @Inject(
            method = "handleAcceptTeleportPacket",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/server/network/ServerGamePacketListenerImpl;handlePlayerPositionChange(DDDFFZZ)V"))
    private void networked$measureFromNewPlace(ServerboundAcceptTeleportationPacket packet, CallbackInfo callback) {
        if (ServerConfig.PLAYER_LANE.get()) {
            this.resetPosition();
        }
    }

    /** Vanilla treats more packets than this as cheating, and then allows only as much way as for a single one. */
    @ModifyExpressionValue(method = "handlePlayerPositionChange", at = @At(value = "CONSTANT", args = "intValue=5"))
    private int networked$allowPacketsOfFreeze(int mostPackets) {
        return mostPackets + this.networked$ticksToAllowFor();
    }

    /** Vehicles have no such count, so the way itself has to be longer. It is a squared distance, as for players. */
    @ModifyExpressionValue(method = "handleMoveVehicle", at = @At(value = "CONSTANT", args = "doubleValue=100.0"))
    private double networked$allowWayOfFreeze(double mostDistanceSquared) {
        return mostDistanceSquared * Math.max(this.networked$ticksToAllowFor(), 1);
    }

    @Unique
    private int networked$ticksToAllowFor() {
        if (!PlayerTime.isOn()) {
            return 0;
        }

        long now = System.nanoTime();
        long nanosPerTick = this.player.level().tickRateManager().nanosecondsPerTick();
        int ticksFrozen = this.networked$moveAllowance.ticks(now, nanosPerTick);
        int ticksHeld = this.networked$heldPackets.ticksHeld(now, nanosPerTick);

        return Math.max(ticksFrozen, ticksHeld);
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
