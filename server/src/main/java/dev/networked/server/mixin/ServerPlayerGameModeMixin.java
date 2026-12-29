package dev.networked.server.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.logging.LogUtils;
import dev.networked.common.protocol.Verdict;
import dev.networked.common.protocol.VerdictPayload;
import dev.networked.server.ServerConfig;
import dev.networked.server.clock.ServerClocks;
import dev.networked.server.compat.Tt20;
import dev.networked.server.lane.PlayerTime;
import dev.networked.server.mining.DigQueue;
import dev.networked.server.mining.DigTimer;
import dev.networked.server.mining.PendingDig;
import dev.networked.server.mining.Stance;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerPlayerGameMode;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import org.objectweb.asm.Opcodes;
import org.slf4j.Logger;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Makes vanilla's digging code read a real-time clock, and adds a queue for blocks the client finished too early.
 */
@Mixin(ServerPlayerGameMode.class)
abstract class ServerPlayerGameModeMixin implements DigTimer {
    /**
     * Digs that need longer than this are left to vanilla. An honest client is only early by network jitter or a
     * stutter, or by up to 5 times the digging time if it finished while jumping.
     */
    @Unique
    private static final int NETWORKED$MAX_WAIT_TICKS = 60;

    /** What vanilla calls the progress of a block that shows no cracks. */
    @Unique
    private static final int NETWORKED$NO_CRACKS = -1;

    @Unique
    private static final Logger NETWORKED$LOGGER = LogUtils.getLogger();

    @Shadow
    protected ServerLevel level;

    @Shadow
    @Final
    protected ServerPlayer player;

    @Shadow
    private boolean isDestroyingBlock;

    @Shadow
    private int destroyProgressStart;

    @Shadow
    private int gameTicks;

    @Shadow
    private int lastSentState;

    @Unique
    private final DigQueue networked$queue = new DigQueue();

    @Unique
    private boolean networked$hasPacketArrival;

    @Unique
    private long networked$packetArrival;

    @Unique
    private boolean networked$realTime;

    /** Keeps {@link #gameTicks} from jumping when real-time mining is switched on. */
    @Unique
    private int networked$clockOffset;

    @Shadow
    public abstract boolean destroyBlock(BlockPos pos);

    @Override
    public void networked$setPacketArrival(long nanos) {
        this.networked$hasPacketArrival = true;
        this.networked$packetArrival = nanos;
    }

    /** For other mods, which may call this without a packet and outside the player's tick. */
    @WrapMethod(method = "handleBlockBreakAction")
    private void networked$digInPlayerTime(BlockPos position, ServerboundPlayerActionPacket.Action action, Direction face, int maxBuildHeight, int sequence, Operation<Void> dig) {
        Stance.turnHead(this.player);
        PlayerTime.run(() -> dig.call(position, action, face, maxBuildHeight, sequence));
    }

    @WrapMethod(method = "tick")
    private void networked$tickInPlayerTime(Operation<Void> tick) {
        PlayerTime.run(tick::call);
    }

    @Inject(method = "tick", at = @At("HEAD"))
    private void networked$tick(CallbackInfo callback) {
        this.networked$moveClockTo(System.nanoTime());

        if (this.networked$realTime) {
            // Vanilla adds one straight after this.
            this.gameTicks--;
        }
    }

    @Inject(method = "handleBlockBreakAction", at = @At("HEAD"))
    private void networked$useArrivalTime(BlockPos position, ServerboundPlayerActionPacket.Action action, Direction face, int maxBuildHeight, int sequence, CallbackInfo callback) {
        // Other mods may call this without a packet.
        long digNanos = this.networked$hasPacketArrival ? this.networked$packetArrival : System.nanoTime();
        this.networked$moveClockTo(digNanos);
        this.networked$hasPacketArrival = false;
    }

    /** Sets vanilla's tick counter to a moment in real time, and finishes the queued blocks that are done by then. */
    @Unique
    private void networked$moveClockTo(long nanos) {
        boolean realTime = this.networked$shouldUseRealTime();
        int clock = ServerClocks.ticksAt(nanos);

        if (realTime) {
            boolean justSwitchedOn = !this.networked$realTime;

            if (justSwitchedOn) {
                this.networked$clockOffset = this.gameTicks - clock;
            }

            this.gameTicks = clock + this.networked$clockOffset;
        }

        this.networked$realTime = realTime;
        this.networked$finishPending(clock + this.networked$clockOffset);
    }

    @Unique
    private boolean networked$shouldUseRealTime() {
        // Fake players belong to other mods, which decide for themselves how fast they tick.
        if (!ServerConfig.REAL_TIME_MINING.get() || this.player.isFakePlayer()) {
            return false;
        }

        // Unless it is told to leave players alone, TT20 already makes up for a slow server. Both together would mine too fast.
        return PlayerTime.isOn() || !Tt20.isLoaded();
    }

    /** Applies when the client says a block is finished: time spent on queued blocks does not count for this one. */
    @ModifyExpressionValue(
            method = "handleBlockBreakAction",
            at = @At(value = "FIELD", target = "Lnet/minecraft/server/level/ServerPlayerGameMode;destroyProgressStart:I", opcode = Opcodes.GETFIELD))
    private int networked$startAfterPending(int startTick) {
        return Math.max(startTick, this.networked$queue.freeAt());
    }

    /** Reached when the client says a block is finished and the server disagrees. */
    @Inject(
            method = "handleBlockBreakAction",
            at = @At(value = "FIELD", target = "Lnet/minecraft/server/level/ServerPlayerGameMode;hasDelayedDestroy:Z", ordinal = 0),
            cancellable = true)
    private void networked$queueUnfinished(BlockPos position, ServerboundPlayerActionPacket.Action action, Direction face, int maxBuildHeight, int sequence, CallbackInfo callback) {
        if (!this.networked$realTime) {
            return;
        }

        BlockState state = this.level.getBlockState(position);
        float progressPerTick = state.getDestroyProgress(this.player, this.level, position);
        int startTick = this.destroyProgressStart;
        Stance stance = Stance.of(this.player);
        ItemStack tool = this.player.getMainHandItem();
        PendingDig dig = new PendingDig(position.immutable(), state.getBlock(), startTick, sequence, progressPerTick, stance, tool);

        boolean canBreak = progressPerTick > 0.0F;
        boolean accepted = canBreak && this.networked$queue.ticksUntilDone(dig, this.gameTicks) <= NETWORKED$MAX_WAIT_TICKS;
        boolean nothingQueued = this.networked$queue.current() == null;

        if (!accepted && nothingQueued) {
            // Vanilla finishes one such block in the background.
            return;
        }

        callback.cancel();
        this.networked$stopDigging(position);

        if (accepted) {
            this.networked$queue.add(dig);
            VerdictPayload.send(this.player, sequence, Verdict.PENDING);
        }
    }

    @Unique
    private void networked$stopDigging(BlockPos position) {
        this.isDestroyingBlock = false;
        this.lastSentState = NETWORKED$NO_CRACKS;
        this.level.destroyBlockProgress(this.player.getId(), position, NETWORKED$NO_CRACKS);
    }

    @Inject(method = "setLevel", at = @At("HEAD"))
    private void networked$forgetPending(ServerLevel newLevel, CallbackInfo callback) {
        if (newLevel != this.level) {
            this.networked$queue.clear();
        }
    }

    /** Works through the queue until it is empty or its first block needs more time. */
    @Unique
    private void networked$finishPending(int now) {
        PendingDig dig = this.networked$queue.current();

        while (dig != null) {
            Verdict verdict = this.networked$judgeInStance(dig, now);

            if (verdict == Verdict.PENDING) {
                return;
            }

            this.networked$sendVerdict(dig, verdict);
            dig = this.networked$queue.current();
        }
    }

    /** The block is finished by the tool that mined it, whatever the player does since. */
    @Unique
    private Verdict networked$judgeInStance(PendingDig dig, int now) {
        return dig.stance().resume(this.player, () -> this.networked$judge(dig, now));
    }

    @Unique
    private void networked$sendVerdict(PendingDig dig, Verdict verdict) {
        BlockPos position = dig.position();

        if (this.level.isLoaded(position)) {
            // The block has to arrive before the verdict, or the client would briefly show the old one.
            this.player.connection.send(new ClientboundBlockUpdatePacket(this.level, position));
        }

        VerdictPayload.send(this.player, dig.actionId(), verdict);
    }

    /** Removes the dig from the queue unless the verdict is {@code PENDING}. */
    @Unique
    private Verdict networked$judge(PendingDig dig, int now) {
        BlockPos position = dig.position();

        if (!this.level.isLoaded(position)) {
            this.networked$queue.dropCurrent();
            return Verdict.REJECTED;
        }

        BlockState state = this.level.getBlockState(position);

        if (!state.is(dig.block())) {
            this.networked$queue.dropCurrent();
            return state.isAir() ? Verdict.ACCEPTED : Verdict.REJECTED;
        }

        // An empty hand may have picked something up since, which is no reason to undo the work.
        boolean minedWithTool = !dig.tool().isEmpty();

        if (minedWithTool && this.player.getMainHandItem() != dig.tool()) {
            this.networked$queue.dropCurrent();
            return Verdict.REJECTED;
        }

        dig.improveSpeed(state.getDestroyProgress(this.player, this.level, position));

        if (!this.networked$queue.isCurrentDone(now)) {
            return Verdict.PENDING;
        }

        this.networked$queue.finishCurrent();
        return this.networked$breakBlock(dig);
    }

    @Unique
    private Verdict networked$breakBlock(PendingDig dig) {
        BlockPos position = dig.position();

        try {
            if (this.destroyBlock(position)) {
                return Verdict.ACCEPTED;
            }
        } catch (RuntimeException exception) {
            // From another mod. Vanilla only logs what goes wrong while it handles a packet, but this may be a tick.
            NETWORKED$LOGGER.error("Could not finish breaking {} at {}", dig.block(), position, exception);
        }

        // Mods that break blocks in their own way cancel the original break.
        boolean isStillThere = this.level.getBlockState(position).is(dig.block());
        return isStillThere ? Verdict.REJECTED : Verdict.ACCEPTED;
    }
}
