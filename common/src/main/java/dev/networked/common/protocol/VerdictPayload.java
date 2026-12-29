package dev.networked.common.protocol;

import dev.networked.common.NetworkedCommon;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;

/** Tells a client what became of one predicted action. The id is vanilla's prediction sequence number. */
public record VerdictPayload(int actionId, Verdict verdict) implements CustomPacketPayload {
    private static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath(NetworkedCommon.MOD_ID, "verdict");

    public static final Type<VerdictPayload> TYPE = new Type<>(ID);

    public static final StreamCodec<ByteBuf, VerdictPayload> CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, VerdictPayload::actionId,
            ByteBufCodecs.idMapper(ordinal -> Verdict.values()[ordinal], Verdict::ordinal), VerdictPayload::verdict,
            VerdictPayload::new);

    /** Does nothing for players without the mod, who fall back to vanilla behaviour. */
    public static void send(ServerPlayer player, int actionId, Verdict verdict) {
        if (player.connection.hasChannel(TYPE)) {
            PacketDistributor.sendToPlayer(player, new VerdictPayload(actionId, verdict));
        }
    }

    @Override
    public Type<VerdictPayload> type() {
        return TYPE;
    }
}
