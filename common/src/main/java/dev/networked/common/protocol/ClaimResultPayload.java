package dev.networked.common.protocol;

import dev.networked.common.NetworkedCommon;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Server to client: the answer to a {@link ClaimItemPayload}. {@code retryAfterMillis} is 0 unless too early. */
public record ClaimResultPayload(int claimId, int entityId, ClaimStatus status, int retryAfterMillis) implements CustomPacketPayload {
    private static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath(NetworkedCommon.MOD_ID, "claim_result");

    public static final Type<ClaimResultPayload> TYPE = new Type<>(ID);

    public static final StreamCodec<ByteBuf, ClaimResultPayload> CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, ClaimResultPayload::claimId,
            ByteBufCodecs.VAR_INT, ClaimResultPayload::entityId,
            ByteBufCodecs.idMapper(ordinal -> ClaimStatus.values()[ordinal], ClaimStatus::ordinal), ClaimResultPayload::status,
            ByteBufCodecs.VAR_INT, ClaimResultPayload::retryAfterMillis,
            ClaimResultPayload::new);

    @Override
    public Type<ClaimResultPayload> type() {
        return TYPE;
    }
}
