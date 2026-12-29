package dev.networked.common.protocol;

import dev.networked.common.NetworkedCommon;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Client to server: "I am touching this dropped item and want it." Answered with {@link ClaimResultPayload}. */
public record ClaimItemPayload(int claimId, int entityId) implements CustomPacketPayload {
    private static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath(NetworkedCommon.MOD_ID, "claim_item");

    public static final Type<ClaimItemPayload> TYPE = new Type<>(ID);

    public static final StreamCodec<ByteBuf, ClaimItemPayload> CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, ClaimItemPayload::claimId,
            ByteBufCodecs.VAR_INT, ClaimItemPayload::entityId,
            ClaimItemPayload::new);

    @Override
    public Type<ClaimItemPayload> type() {
        return TYPE;
    }
}
