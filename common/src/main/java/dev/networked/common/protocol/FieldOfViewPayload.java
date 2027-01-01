package dev.networked.common.protocol;

import dev.networked.common.NetworkedCommon;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Client to server: how much the player sees at once, in degrees, so that the server can load that first. */
public record FieldOfViewPayload(float width, float height) implements CustomPacketPayload {
    private static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath(NetworkedCommon.MOD_ID, "field_of_view");

    public static final Type<FieldOfViewPayload> TYPE = new Type<>(ID);

    public static final StreamCodec<ByteBuf, FieldOfViewPayload> CODEC = StreamCodec.composite(
            ByteBufCodecs.FLOAT, FieldOfViewPayload::width,
            ByteBufCodecs.FLOAT, FieldOfViewPayload::height,
            FieldOfViewPayload::new);

    @Override
    public Type<FieldOfViewPayload> type() {
        return TYPE;
    }
}
