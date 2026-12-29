package dev.networked.selftest;

import net.minecraft.network.FriendlyByteBuf;

/** What the {@link ActionTest} asks of the {@link ActionStage}. */
record StageRequest(int kind, int value, boolean flag) {
    /** Sets up a new scenario with {@code value} ms of lag, in one piece if {@code flag} is false. */
    static final int PREPARE = 0;

    /** Switches Networked on or off. */
    static final int USE_NETWORKED = 1;

    static final int GIVE_EFFECT = 2;
    static final int DROP_ITEM = 3;
    static final int COUNT_TICKS = 4;

    void write(FriendlyByteBuf buffer) {
        buffer.writeVarInt(this.kind);
        buffer.writeVarInt(this.value);
        buffer.writeBoolean(this.flag);
    }

    static StageRequest read(FriendlyByteBuf buffer) {
        return new StageRequest(buffer.readVarInt(), buffer.readVarInt(), buffer.readBoolean());
    }
}
