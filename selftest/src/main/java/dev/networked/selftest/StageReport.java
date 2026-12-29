package dev.networked.selftest;

import net.minecraft.network.FriendlyByteBuf;

/** What the server saw. Times are those of {@link Clock#now}, so both sides must run on one machine. */
record StageReport(int kind, double value) {
    /** The pig's entity id. */
    static final int READY = 0;

    static final int PLACED_AT = 1;
    static final int ARROW_SPEED = 2;
    static final int COOLDOWN_MILLIS = 3;
    static final int PLAYER_TICKS_PER_SECOND = 4;
    static final int SERVER_TPS = 5;

    void write(FriendlyByteBuf buffer) {
        buffer.writeVarInt(this.kind);
        buffer.writeDouble(this.value);
    }

    static StageReport read(FriendlyByteBuf buffer) {
        return new StageReport(buffer.readVarInt(), buffer.readDouble());
    }
}
