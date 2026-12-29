package dev.networked.server.lane;

import net.minecraft.network.protocol.Packet;
import net.minecraft.server.TickTask;
import net.minecraft.server.network.ServerGamePacketListenerImpl;

/**
 * Work that a player's packet left for the server thread. It waits in vanilla's queue and in the {@link PlayerLane} at
 * the same time. Whichever comes first runs it, and it does nothing the second time.
 */
public final class LaneTask extends TickTask {
    final ServerGamePacketListenerImpl sender;
    final PacketKind kind;

    /** Server thread only. */
    private boolean done;

    LaneTask(int tick, Runnable work, ServerGamePacketListenerImpl sender, Packet<?> packet) {
        super(tick, work);
        this.sender = sender;
        this.kind = PacketKind.of(packet);
    }

    boolean isDone() {
        return this.done;
    }

    @Override
    public void run() {
        if (this.done) {
            return;
        }

        this.done = true;
        PlayerLane.perform(this, super::run);
    }
}
