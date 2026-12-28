package dev.bcp.common.protocol;

import dev.bcp.common.BcpCommon;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Client to server: "I am touching this dropped item and want it." Answered with {@link ClaimResultPayload}. */
public record ClaimItemPayload(int claimId, int entityId) implements CustomPacketPayload {
    public static final Type<ClaimItemPayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(BcpCommon.MOD_ID, "claim_item"));
    public static final StreamCodec<ByteBuf, ClaimItemPayload> CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, ClaimItemPayload::claimId,
            ByteBufCodecs.VAR_INT, ClaimItemPayload::entityId,
            ClaimItemPayload::new);

    @Override
    public Type<ClaimItemPayload> type() {
        return TYPE;
    }
}
