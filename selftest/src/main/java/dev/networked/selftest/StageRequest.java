package dev.networked.selftest;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** What the {@link ActionTest} asks of the {@link ActionStage}. */
record StageRequest(int kind, int value, boolean flag) implements CustomPacketPayload {
    /** Sets up a new scenario with {@code value} ms of lag, in one piece if {@code flag} is false. */
    static final int PREPARE = 0;

    /** Switches Networked on or off. */
    static final int USE_NETWORKED = 1;

    static final int GIVE_EFFECT = 2;
    static final int DROP_ITEM = 3;
    static final int COUNT_TICKS = 4;

    static final Type<StageRequest> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("networkedselftest", "request"));
    static final StreamCodec<ByteBuf, StageRequest> CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, StageRequest::kind,
            ByteBufCodecs.VAR_INT, StageRequest::value,
            ByteBufCodecs.BOOL, StageRequest::flag,
            StageRequest::new);

    @Override
    public Type<StageRequest> type() {
        return TYPE;
    }
}
