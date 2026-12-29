package dev.networked.selftest;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** What the server saw. Times are those of {@link Clock#now}, so both sides must run on one machine. */
record StageReport(int kind, double value) implements CustomPacketPayload {
    /** The pig's entity id. */
    static final int READY = 0;

    static final int PLACED_AT = 1;
    static final int ARROW_SPEED = 2;
    static final int COOLDOWN_MILLIS = 3;
    static final int PLAYER_TICKS_PER_SECOND = 4;
    static final int SERVER_TPS = 5;

    static final Type<StageReport> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("networkedselftest", "report"));
    static final StreamCodec<ByteBuf, StageReport> CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, StageReport::kind,
            ByteBufCodecs.DOUBLE, StageReport::value,
            StageReport::new);

    @Override
    public Type<StageReport> type() {
        return TYPE;
    }
}
