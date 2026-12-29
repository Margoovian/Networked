package dev.networked.common.protocol;

import dev.networked.common.NetworkedCommon;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;

/** Client to server: "I am touching this dropped item and want it." Answered with {@link ClaimResultPayload}. */
public record ClaimItemPayload(int claimId, int entityId) {
    private static final ResourceLocation ID = new ResourceLocation(NetworkedCommon.MOD_ID, "claim_item");

    public static final MessageChannel<ClaimItemPayload> CHANNEL =
            new MessageChannel<>(ID, ClaimItemPayload.class, ClaimItemPayload::write, ClaimItemPayload::read);

    private void write(FriendlyByteBuf buffer) {
        buffer.writeVarInt(this.claimId);
        buffer.writeVarInt(this.entityId);
    }

    private static ClaimItemPayload read(FriendlyByteBuf buffer) {
        return new ClaimItemPayload(buffer.readVarInt(), buffer.readVarInt());
    }
}
