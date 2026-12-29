package dev.networked.common.protocol;

import dev.networked.common.NetworkedCommon;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;

/** Server to client: the answer to a {@link ClaimItemPayload}. {@code retryAfterMillis} is 0 unless too early. */
public record ClaimResultPayload(int claimId, int entityId, ClaimStatus status, int retryAfterMillis) {
    private static final ResourceLocation ID = new ResourceLocation(NetworkedCommon.MOD_ID, "claim_result");

    public static final MessageChannel<ClaimResultPayload> CHANNEL =
            new MessageChannel<>(ID, ClaimResultPayload.class, ClaimResultPayload::write, ClaimResultPayload::read);

    private void write(FriendlyByteBuf buffer) {
        buffer.writeVarInt(this.claimId);
        buffer.writeVarInt(this.entityId);
        buffer.writeEnum(this.status);
        buffer.writeVarInt(this.retryAfterMillis);
    }

    private static ClaimResultPayload read(FriendlyByteBuf buffer) {
        return new ClaimResultPayload(buffer.readVarInt(), buffer.readVarInt(), buffer.readEnum(ClaimStatus.class), buffer.readVarInt());
    }
}
