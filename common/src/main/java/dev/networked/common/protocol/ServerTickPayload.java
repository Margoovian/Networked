package dev.networked.common.protocol;

import dev.networked.common.NetworkedCommon;
import java.util.List;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;

/**
 * Tells a client that the server has finished a tick. Everything that happened in the tick was sent before this, or is in here.
 *
 * @param mobPaths of the mobs that changed their plans, all in one message because its name takes more bytes than a path
 */
public record ServerTickPayload(int tick, List<MobPath> mobPaths) {
    private static final ResourceLocation ID = new ResourceLocation(NetworkedCommon.MOD_ID, "tick");

    public static final MessageChannel<ServerTickPayload> CHANNEL =
            new MessageChannel<>(ID, ServerTickPayload.class, ServerTickPayload::write, ServerTickPayload::read);

    /** Does nothing for players without the mod, or with a version of it that does not know this message. */
    public void sendTo(ServerPlayer player) {
        CHANNEL.sendTo(player, this);
    }

    public static boolean isKnownTo(ServerPlayer player) {
        return CHANNEL.isKnownTo(player);
    }

    private void write(FriendlyByteBuf buffer) {
        buffer.writeVarInt(this.tick);
        MobPathsCodec.encode(buffer, this.mobPaths);
    }

    private static ServerTickPayload read(FriendlyByteBuf buffer) {
        return new ServerTickPayload(buffer.readVarInt(), MobPathsCodec.decode(buffer));
    }
}
