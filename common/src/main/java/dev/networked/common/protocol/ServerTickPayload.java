package dev.networked.common.protocol;

import dev.networked.common.NetworkedCommon;
import io.netty.buffer.ByteBuf;
import java.util.List;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * Tells a client that the server has finished a tick. Everything that happened in the tick was sent before this, or is in here.
 *
 * @param mobPaths of the mobs that changed their plans, all in one message because its name takes more bytes than a path
 */
public record ServerTickPayload(int tick, List<MobPath> mobPaths) implements CustomPacketPayload {
    private static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath(NetworkedCommon.MOD_ID, "tick");

    public static final Type<ServerTickPayload> TYPE = new Type<>(ID);

    public static final StreamCodec<ByteBuf, ServerTickPayload> CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, ServerTickPayload::tick,
            new MobPathsCodec(), ServerTickPayload::mobPaths,
            ServerTickPayload::new);

    /** Does nothing for players without the mod, or with a version of it that does not know this message. */
    public void sendTo(ServerPlayer player) {
        if (isKnownTo(player)) {
            PacketDistributor.sendToPlayer(player, this);
        }
    }

    public static boolean isKnownTo(ServerPlayer player) {
        return player.connection.hasChannel(TYPE);
    }

    @Override
    public Type<ServerTickPayload> type() {
        return TYPE;
    }
}
