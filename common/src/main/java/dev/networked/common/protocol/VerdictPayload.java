package dev.networked.common.protocol;

import dev.networked.common.NetworkedCommon;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;

/** Tells a client what became of one predicted action. The id is vanilla's prediction sequence number. */
public record VerdictPayload(int actionId, Verdict verdict) {
    private static final ResourceLocation ID = new ResourceLocation(NetworkedCommon.MOD_ID, "verdict");

    public static final MessageChannel<VerdictPayload> CHANNEL =
            new MessageChannel<>(ID, VerdictPayload.class, VerdictPayload::write, VerdictPayload::read);

    /** Does nothing for players without the mod, who fall back to vanilla behaviour. */
    public static void send(ServerPlayer player, int actionId, Verdict verdict) {
        CHANNEL.sendTo(player, new VerdictPayload(actionId, verdict));
    }

    private void write(FriendlyByteBuf buffer) {
        buffer.writeVarInt(this.actionId);
        buffer.writeEnum(this.verdict);
    }

    private static VerdictPayload read(FriendlyByteBuf buffer) {
        return new VerdictPayload(buffer.readVarInt(), buffer.readEnum(Verdict.class));
    }
}
