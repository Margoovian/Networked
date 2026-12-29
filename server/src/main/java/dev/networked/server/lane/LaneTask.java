package dev.networked.server.lane;

import net.minecraft.network.protocol.Packet;
import net.minecraft.server.TickTask;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.neoforged.neoforge.network.handling.QueuedPacket;

/**
 * Work that a player's packet left for the server thread. It waits in vanilla's queues and in the {@link PlayerLane} at
 * the same time. Whichever comes first runs it, and it does nothing after that.
 *
 * <p>While its sender waits for a chunk, running it does nothing. Then only the lane still has it, and tries again.
 */
public final class LaneTask extends TickTask implements QueuedPacket {
    final ServerGamePacketListenerImpl sender;
    final Packet<?> packet;
    final PacketKind kind;

    /** Server thread only. */
    private boolean done;

    /** Server thread only. */
    private boolean held;

    LaneTask(int tick, Runnable work, ServerGamePacketListenerImpl sender, Packet<?> packet) {
        super(tick, work);
        this.sender = sender;
        this.packet = packet;
        this.kind = PacketKind.of(packet);
    }

    boolean isDone() {
        return this.done;
    }

    boolean isHeld() {
        return this.held;
    }

    void markHeld() {
        this.held = true;
    }

    @Override
    public void run() {
        if (this.done || PlayerLane.mustWait(this)) {
            return;
        }

        this.done = true;
        PlayerLane.perform(this, super::run);
    }

    /** From vanilla's queue of packets, which does not deal with errors by itself. */
    @Override
    public void handle() {
        PlayerLane.runTask(this.sender.player.level().getServer(), this);
    }
}
