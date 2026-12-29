package dev.networked.common.protocol;

import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.Connection;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.simple.SimpleChannel;

/**
 * Carries one kind of message. Each kind has a channel of its own, because Forge only tells which channels the other side has.
 * So a newer version may add messages, and still talk to an older one.
 */
public final class MessageChannel<T> {
    private static final String PROTOCOL_VERSION = "1";
    private static final int ONLY_MESSAGE = 0;

    private final ResourceLocation id;
    private final Class<T> type;
    private final BiConsumer<T, FriendlyByteBuf> encoder;
    private final Function<FriendlyByteBuf, T> decoder;
    private final SimpleChannel channel;

    /** Create it while mods are being constructed. Later, Forge takes no more channels. */
    public MessageChannel(ResourceLocation id, Class<T> type, BiConsumer<T, FriendlyByteBuf> encoder, Function<FriendlyByteBuf, T> decoder) {
        this.id = id;
        this.type = type;
        this.encoder = encoder;
        this.decoder = decoder;

        // Optional: players and servers without the mod can still connect.
        Predicate<String> acceptedVersions = NetworkRegistry.acceptMissingOr(PROTOCOL_VERSION);
        this.channel = NetworkRegistry.newSimpleChannel(id, () -> PROTOCOL_VERSION, acceptedVersions, acceptedVersions);
    }

    public ResourceLocation id() {
        return this.id;
    }

    /** Messages to the server. The handler runs on the <strong>network thread</strong>, without waiting for a tick. */
    public void handleOnServer(BiConsumer<ServerPlayer, T> handler) {
        this.builder(NetworkDirection.PLAY_TO_SERVER)
                .consumerNetworkThread((T message, Supplier<NetworkEvent.Context> context) -> {
                    ServerPlayer sender = context.get().getSender();
                    context.get().setPacketHandled(true);

                    if (sender != null) {
                        handler.accept(sender, message);
                    }
                })
                .add();
    }

    /** Messages to the client. The handler runs on the main thread. */
    public void handleOnClient(Consumer<T> handler) {
        this.builder(NetworkDirection.PLAY_TO_CLIENT)
                .consumerMainThread((message, context) -> handler.accept(message))
                .add();
    }

    private SimpleChannel.MessageBuilder<T> builder(NetworkDirection direction) {
        return this.channel
                .messageBuilder(this.type, ONLY_MESSAGE, direction)
                .encoder(this.encoder)
                .decoder(this.decoder);
    }

    /** False for players without the mod, or with a version of it that does not know this message. */
    public boolean isKnownTo(ServerPlayer player) {
        return this.isKnownTo(player.connection.connection);
    }

    /** Client only. */
    public boolean isKnownToServer() {
        ClientPacketListener listener = Minecraft.getInstance().getConnection();
        return listener != null && this.isKnownTo(listener.getConnection());
    }

    private boolean isKnownTo(Connection connection) {
        // Fake players of other mods have no real connection.
        return connection.channel() != null && this.channel.isRemotePresent(connection);
    }

    /** Does nothing for players who do not know this message. */
    public void sendTo(ServerPlayer player, T message) {
        if (this.isKnownTo(player)) {
            this.channel.sendTo(message, player.connection.connection, NetworkDirection.PLAY_TO_CLIENT);
        }
    }

    /** Client only. */
    public void sendToServer(T message) {
        this.channel.sendToServer(message);
    }
}
