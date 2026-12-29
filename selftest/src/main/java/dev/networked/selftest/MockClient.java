package dev.networked.selftest;

import com.mojang.authlib.GameProfile;
import dev.networked.common.protocol.ClaimItemPayload;
import dev.networked.common.protocol.ClaimResultPayload;
import dev.networked.common.protocol.ClaimStatus;
import dev.networked.common.protocol.ServerTickPayload;
import dev.networked.common.protocol.VerdictPayload;
import dev.networked.server.lane.PlayerLane;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelOutboundHandlerAdapter;
import io.netty.channel.ChannelPromise;
import io.netty.channel.embedded.EmbeddedChannel;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.network.Connection;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientboundBlockChangedAckPacket;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundBundlePacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.network.protocol.game.ClientboundDisconnectPacket;
import net.minecraft.network.protocol.game.ClientboundKeepAlivePacket;
import net.minecraft.network.protocol.game.ClientboundMoveEntityPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ClientboundTeleportEntityPacket;
import net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket;
import net.minecraft.network.protocol.game.ServerboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ServerboundKeepAlivePacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.fml.util.thread.SidedThreadGroups;
import net.minecraftforge.network.NetworkHooks;

/**
 * A survival player whose connection counts as having the Networked client mod. It has its own network thread, and remembers
 * the claim answers and inventory updates it was sent, in order.
 *
 * <p>The server does not tick this player's connection, so vanilla never picks anything up for it unless a test calls
 * {@link #vanillaTick}. Everything except the {@code send} methods must be called on the server thread.
 */
final class MockClient {
    private static final ResourceLocation REGISTER_CHANNELS = new ResourceLocation("minecraft", "register");

    private static final long ANSWER_TIMEOUT_NANOS = 1_000_000_000L;

    /** More than the packets that any test sends before it calls {@link #handleDuringThisTick}. */
    private static final int SAFE_POINTS = 5;

    private static final int INVENTORY_MENU = 0;
    private static final int HOTBAR_SIZE = 9;
    private static final int HOTBAR_START_IN_MENU = 36;

    final ServerPlayer player;

    private final Connection connection = new Connection(PacketFlow.SERVERBOUND);
    private final EmbeddedChannel channel;
    private final ExecutorService networkThread;

    final List<Object> received = new CopyOnWriteArrayList<>();
    private int lastClaimId;

    /** Bots run for a long time and nobody reads what they were sent. */
    private volatile boolean remember = true;

    /** Set when the server says goodbye. Like a real connection, this one stays open until that has been sent. */
    private volatile ChannelPromise goodbye;

    /** Where the server put a bot that it did not believe, until the bot has noticed. */
    volatile Vec3 sentBackTo;
    final AtomicInteger timesSentBack = new AtomicInteger();

    MockClient(ServerLevel level, String name, Vec3 position) {
        this.networkThread = Executors.newSingleThreadExecutor(work -> createNetworkThread(name, work));

        this.player = new ServerPlayer(level.getServer(), level, new GameProfile(UUID.randomUUID(), name));

        this.channel = new EmbeddedChannel(this.connection);
        this.channel.pipeline().addFirst(new Recorder());
        negotiate(this.connection);

        level.getServer().getPlayerList().placeNewPlayer(this.connection, this.player);
        this.player.setGameMode(GameType.SURVIVAL);
        this.teleport(position);
    }

    /** Forge tells the side by the thread, and refuses packets that arrive on the wrong one. */
    private static Thread createNetworkThread(String name, Runnable work) {
        Thread thread = new Thread(SidedThreadGroups.SERVER, work, "Mock network " + name);
        thread.setDaemon(true);

        return thread;
    }

    /** Tells the server that the client knows Networked's messages, in the way that clients of other mod loaders do. */
    static void negotiate(Connection connection) {
        List<ResourceLocation> channels = List.of(VerdictPayload.CHANNEL.id(), ClaimResultPayload.CHANNEL.id(), ServerTickPayload.CHANNEL.id());
        FriendlyByteBuf names = new FriendlyByteBuf(Unpooled.buffer());

        for (ResourceLocation channel : channels) {
            names.writeCharSequence(channel + "\0", StandardCharsets.UTF_8);
        }

        NetworkHooks.onCustomPayload(new ServerboundCustomPayloadPacket(REGISTER_CHANNELS, names), connection);
    }

    /** Moves the player from the server's side. The client confirms at once, so its own movement keeps working. */
    void teleport(Vec3 position) {
        this.player.connection.teleport(position.x, position.y, position.z, 0.0F, 0.0F);

        Optional<ClientboundPlayerPositionPacket> latestTeleport = this.received.stream()
                .filter(ClientboundPlayerPositionPacket.class::isInstance)
                .map(ClientboundPlayerPositionPacket.class::cast)
                .reduce((first, second) -> second);

        latestTeleport.ifPresent(packet -> {
            ServerboundAcceptTeleportationPacket confirmation = new ServerboundAcceptTeleportationPacket(packet.getId());
            this.player.connection.handleAcceptTeleportPacket(confirmation);
        });
    }

    /** One tick of the player, including vanilla's own item pickup. */
    void vanillaTick() {
        this.player.doTick();
    }

    /** Lets the server tick this connection too, which it otherwise does not. */
    void tickLikeARealPlayer() {
        this.letServerTick();
        this.remember = false;
    }

    /** The same, but it still remembers what it is sent, and does not answer when the server moves it. */
    void letServerTick() {
        List<Connection> connections = this.player.server.getConnection().getConnections();

        synchronized (connections) {
            connections.add(this.connection);
        }
    }

    boolean wasKicked() {
        return this.goodbye != null;
    }

    /** The server's goodbye has been sent, so the connection closes. */
    void finishKick() {
        this.goodbye.trySuccess();
    }

    void leave() {
        if (this.connection.isConnected()) {
            this.connection.disconnect(Component.literal("Test over"));
            this.connection.handleDisconnection();
        }

        this.networkThread.shutdown();
    }

    /** Walks there in one packet. As in a real server, the packet waits for the server thread. */
    void sendMove(Vec3 position) {
        this.send(new ServerboundMovePlayerPacket.Pos(position.x, position.y, position.z, true));
    }

    /** Returns the claim's id without waiting for anything. */
    int sendClaim(ItemEntity item) {
        this.send(this.nextClaim(item));
        return this.lastClaimId;
    }

    /** Blocks until this client's network thread has handled everything sent so far. */
    void awaitNetwork() {
        try {
            this.networkThread.submit(() -> {}).get(ANSWER_TIMEOUT_NANOS, TimeUnit.NANOSECONDS);
        } catch (Exception exception) {
            throw new GameTestAssertException("The network thread is stuck: " + exception);
        }
    }

    /**
     * Handles everything sent so far. One safe point stops after some milliseconds, so a slow packet leaves the rest to the
     * next one. Needs {@link PlayerLane#useEverySafePoint}.
     */
    void handleDuringThisTick() {
        this.awaitNetwork();

        for (int i = 0; i < SAFE_POINTS; i++) {
            PlayerLane.safePoint(this.player.serverLevel());
        }
    }

    /** Both clients claim the same item from their own network threads, as close together as possible. */
    static void sendRacingClaims(ItemEntity item, MockClient one, MockClient other) {
        CyclicBarrier start = new CyclicBarrier(2);

        for (MockClient client : List.of(one, other)) {
            Packet<?> claim = client.nextClaim(item);

            client.networkThread.execute(() -> {
                try {
                    start.await();
                } catch (Exception exception) {
                    throw new IllegalStateException(exception);
                }

                client.channel.pipeline().fireChannelRead(claim);
            });
        }
    }

    /**
     * Claims an item and returns the first answer. The calling server thread is blocked the whole time, exactly as in a
     * slow tick, so this fails if the answer needs the server thread.
     */
    ClaimResultPayload claimDuringThisTick(ItemEntity item) {
        this.sendClaim(item);
        return this.awaitFirstAnswer();
    }

    /** Blocks until the latest claim has an answer. */
    ClaimResultPayload awaitFirstAnswer() {
        long deadline = System.nanoTime() + ANSWER_TIMEOUT_NANOS;

        while (this.answers().isEmpty()) {
            if (System.nanoTime() > deadline) {
                throw new GameTestAssertException("The claim was not answered while the server thread was busy");
            }

            Thread.onSpinWait();
        }

        return this.results().get(0);
    }

    /** Every answer to the latest claim so far, in order. */
    List<ClaimStatus> answers() {
        return this.results().stream().map(ClaimResultPayload::status).toList();
    }

    /** The final answer to the latest claim. Fails if it has not arrived yet. */
    ClaimStatus finalAnswer() {
        List<ClaimStatus> answers = this.answers();
        ClaimStatus latest = answers.isEmpty() ? ClaimStatus.GRANTED : answers.get(answers.size() - 1);

        if (!latest.isFinal()) {
            throw new GameTestAssertException("The claim never ended. Answers: " + answers);
        }

        return latest;
    }

    /** How many of an item the server really put in the inventory. */
    int count(Item item) {
        return this.player.getInventory().countItem(item);
    }

    /** How many of an item this client had been told about when it received the last answer to its latest claim. */
    int countKnownAtLastAnswer(Item item) {
        List<ClaimResultPayload> results = this.results();
        int lastAnswer = this.received.lastIndexOf(results.get(results.size() - 1));
        Map<Integer, ItemStack> knownSlots = new HashMap<>();

        for (Object packet : this.received.subList(0, lastAnswer)) {
            applyInventoryPacket(packet, knownSlots);
        }

        return knownSlots.values().stream()
                .filter(stack -> stack.is(item))
                .mapToInt(ItemStack::getCount)
                .sum();
    }

    /** Updates the slots, numbered as in the inventory menu, the way a real client would. Ignores other packets and menus. */
    private static void applyInventoryPacket(Object packet, Map<Integer, ItemStack> knownSlots) {
        if (packet instanceof ClientboundContainerSetContentPacket content && content.getContainerId() == INVENTORY_MENU) {
            List<ItemStack> items = content.getItems();

            for (int slot = 0; slot < items.size(); slot++) {
                knownSlots.put(slot, items.get(slot));
            }
        } else if (packet instanceof ClientboundContainerSetSlotPacket update) {
            applySlotUpdate(update, knownSlots);
        }
    }

    private static void applySlotUpdate(ClientboundContainerSetSlotPacket update, Map<Integer, ItemStack> knownSlots) {
        int container = update.getContainerId();
        int slot = update.getSlot();

        if (container == INVENTORY_MENU) {
            knownSlots.put(slot, update.getItem());
        } else if (container == ClientboundContainerSetSlotPacket.PLAYER_INVENTORY) {
            // This form numbers the hotbar from 0. The inventory menu numbers it from 36.
            int menuSlot = slot < HOTBAR_SIZE ? slot + HOTBAR_START_IN_MENU : slot;
            knownSlots.put(menuSlot, update.getItem());
        }
    }

    private List<ClaimResultPayload> results() {
        return this.received.stream()
                .filter(ClaimResultPayload.class::isInstance)
                .map(ClaimResultPayload.class::cast)
                .filter(result -> result.claimId() == this.lastClaimId)
                .toList();
    }

    private Packet<?> nextClaim(ItemEntity item) {
        this.lastClaimId++;
        return ClaimPackets.claim(new ClaimItemPayload(this.lastClaimId, item.getId()));
    }

    void send(Packet<?> packet) {
        this.networkThread.execute(() -> this.channel.pipeline().fireChannelRead(packet));
    }

    /**
     * Keeps the interesting packets and drops the rest. Nothing goes further, because an EmbeddedChannel's own queue
     * is not safe to use from two threads.
     */
    private final class Recorder extends ChannelOutboundHandlerAdapter {
        @Override
        public void write(ChannelHandlerContext context, Object message, ChannelPromise promise) {
            if (message instanceof ClientboundDisconnectPacket) {
                MockClient.this.goodbye = promise;
                return;
            }

            this.handle(message);
            promise.trySuccess();
        }

        @Override
        public void flush(ChannelHandlerContext context) {}

        private void handle(Object message) {
            if (message instanceof ClientboundKeepAlivePacket keepAlive) {
                MockClient.this.send(new ServerboundKeepAlivePacket(keepAlive.getId()));
            }

            if (MockClient.this.remember) {
                this.record(message);
            } else if (message instanceof ClientboundPlayerPositionPacket packet) {
                this.acceptBeingSentBack(packet);
            }
        }

        private void acceptBeingSentBack(ClientboundPlayerPositionPacket packet) {
            MockClient.this.sentBackTo = new Vec3(packet.getX(), packet.getY(), packet.getZ());
            MockClient.this.timesSentBack.incrementAndGet();
            MockClient.this.send(new ServerboundAcceptTeleportationPacket(packet.getId()));
        }

        private void record(Object message) {
            ClaimResultPayload result = ClaimPackets.result(message);

            if (message instanceof ClientboundBundlePacket bundle) {
                bundle.subPackets().forEach(this::handle);
            } else if (result != null) {
                MockClient.this.received.add(result);
            } else if (isInteresting(message)) {
                MockClient.this.received.add(message);
            }
        }

        private static boolean isInteresting(Object message) {
            return message instanceof ClientboundContainerSetContentPacket
                    || message instanceof ClientboundContainerSetSlotPacket
                    || message instanceof ClientboundBlockUpdatePacket
                    || message instanceof ClientboundBlockChangedAckPacket
                    || message instanceof ClientboundMoveEntityPacket
                    || message instanceof ClientboundTeleportEntityPacket
                    || message instanceof ClientboundPlayerPositionPacket;
        }
    }
}
