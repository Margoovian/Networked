package dev.networked.selftest;

import com.mojang.authlib.GameProfile;
import dev.networked.common.protocol.ClaimItemPayload;
import dev.networked.common.protocol.ClaimResultPayload;
import dev.networked.common.protocol.ClaimStatus;
import dev.networked.server.lane.PlayerLane;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelOutboundHandlerAdapter;
import io.netty.channel.ChannelPromise;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.ClientboundDisconnectPacket;
import net.minecraft.network.protocol.common.ClientboundKeepAlivePacket;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.ServerboundKeepAlivePacket;
import net.minecraft.network.protocol.game.ClientboundBlockChangedAckPacket;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundBundlePacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.network.protocol.game.ClientboundEntityPositionSyncPacket;
import net.minecraft.network.protocol.game.ClientboundMoveEntityPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ClientboundSetPlayerInventoryPacket;
import net.minecraft.network.protocol.game.ClientboundTeleportEntityPacket;
import net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket;
import net.minecraft.network.protocol.game.ServerboundClientTickEndPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerConfigurationPacketListenerImpl;
import net.minecraft.world.entity.PositionMoveRotation;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.ConfigSync;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

/**
 * A survival player whose connection counts as having the Networked client mod. It has its own network thread, and remembers
 * the claim answers and inventory updates it was sent, in order.
 *
 * <p>The server does not tick this player's connection, so vanilla never picks anything up for it unless a test calls
 * {@link #vanillaTick}. Everything except the {@code send} methods must be called on the server thread.
 */
final class MockClient {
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
        CommonListenerCookie cookie = CommonListenerCookie.createInitial(new GameProfile(UUID.randomUUID(), name), false);

        ThreadFactory threadFactory = Thread.ofPlatform().daemon().name("Mock network " + name).factory();
        this.networkThread = Executors.newSingleThreadExecutor(threadFactory);

        this.player = new ServerPlayer(level.getServer(), level, cookie.gameProfile(), cookie.clientInformation());

        this.channel = new EmbeddedChannel(this.connection);
        this.channel.pipeline().addFirst(new Recorder());
        negotiate(level.getServer(), this.connection, cookie);

        level.getServer().getPlayerList().placeNewPlayer(this.connection, this.player, cookie);
        this.player.connection.markClientLoaded();
        this.player.setGameMode(GameType.SURVIVAL);
        this.teleport(position);
    }

    /**
     * Pretends that the client has every mod the server has. Otherwise {@code hasChannel} is false, and mods that expect
     * their client half fail when the player joins. NeoForge insists that such a client was sent the configs.
     */
    static void negotiate(MinecraftServer server, Connection connection, CommonListenerCookie cookie) {
        NetworkRegistry.configureMockConnection(connection);
        ConfigSync.syncAllConfigs(new ServerConfigurationPacketListenerImpl(server, connection, cookie));
    }

    /** Moves the player from the server's side. The client confirms at once, so its own movement keeps working. */
    void teleport(Vec3 position) {
        this.player.connection.teleport(position.x, position.y, position.z, 0.0F, 0.0F);
        this.latestTeleport().ifPresent(packet -> this.player.connection.handleAcceptTeleportPacket(confirmationOf(packet)));
    }

    /** The same, but as in a real server, the confirmation waits for the server thread. */
    void teleportAndSendConfirmation(Vec3 position) {
        this.player.connection.teleport(position.x, position.y, position.z, 0.0F, 0.0F);
        this.latestTeleport().ifPresent(packet -> this.send(confirmationOf(packet)));
    }

    private Optional<ClientboundPlayerPositionPacket> latestTeleport() {
        return this.received.stream()
                .filter(ClientboundPlayerPositionPacket.class::isInstance)
                .map(ClientboundPlayerPositionPacket.class::cast)
                .reduce((first, second) -> second);
    }

    private static ServerboundAcceptTeleportationPacket confirmationOf(ClientboundPlayerPositionPacket packet) {
        PositionMoveRotation place = packet.change();
        Vec3 position = place.position();

        return new ServerboundAcceptTeleportationPacket(packet.id(), position.x, position.y, position.z, place.yRot(), place.xRot());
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
        List<Connection> connections = this.player.level().getServer().getConnection().getConnections();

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
        this.sendMove(new ServerboundMovePlayerPacket.Pos(position.x, position.y, position.z, true, false));
    }

    /** Ends the client's tick as well, because the server kicks players who move twice in one. */
    void sendMove(ServerboundMovePlayerPacket packet) {
        this.send(packet);
        this.send(ServerboundClientTickEndPacket.INSTANCE);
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
            throw failure("The network thread is stuck: " + exception);
        }
    }

    /**
     * Handles everything sent so far. One safe point stops after some milliseconds, so a slow packet leaves the rest to the
     * next one. Needs {@link PlayerLane#useEverySafePoint}.
     */
    void handleDuringThisTick() {
        this.awaitNetwork();

        for (int i = 0; i < SAFE_POINTS; i++) {
            PlayerLane.safePoint(this.player.level());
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
                throw failure("The claim was not answered while the server thread was busy");
            }

            Thread.onSpinWait();
        }

        return this.results().getFirst();
    }

    /** Every answer to the latest claim so far, in order. */
    List<ClaimStatus> answers() {
        return this.results().stream().map(ClaimResultPayload::status).toList();
    }

    /** The final answer to the latest claim. Fails if it has not arrived yet. */
    ClaimStatus finalAnswer() {
        List<ClaimStatus> answers = this.answers();

        if (answers.isEmpty() || !answers.getLast().isFinal()) {
            throw failure("The claim never ended. Answers: " + answers);
        }

        return answers.getLast();
    }

    /** How many of an item the server really put in the inventory. */
    int count(Item item) {
        return this.player.getInventory().countItem(item);
    }

    /** How many of an item this client had been told about when it received the last answer to its latest claim. */
    int countKnownAtLastAnswer(Item item) {
        int lastAnswer = this.received.lastIndexOf(this.results().getLast());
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
        if (packet instanceof ClientboundContainerSetContentPacket content && content.containerId() == INVENTORY_MENU) {
            List<ItemStack> items = content.items();

            for (int slot = 0; slot < items.size(); slot++) {
                knownSlots.put(slot, items.get(slot));
            }
        } else if (packet instanceof ClientboundContainerSetSlotPacket update && update.getContainerId() == INVENTORY_MENU) {
            knownSlots.put(update.getSlot(), update.getItem());
        } else if (packet instanceof ClientboundSetPlayerInventoryPacket update) {
            applySlotUpdate(update, knownSlots);
        }
    }

    /** This packet numbers the hotbar from 0. The inventory menu numbers it from 36. */
    private static void applySlotUpdate(ClientboundSetPlayerInventoryPacket update, Map<Integer, ItemStack> knownSlots) {
        int slot = update.slot();
        int menuSlot = slot < HOTBAR_SIZE ? slot + HOTBAR_START_IN_MENU : slot;
        knownSlots.put(menuSlot, update.contents());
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
        return new ServerboundCustomPayloadPacket(new ClaimItemPayload(this.lastClaimId, item.getId()));
    }

    private static GameTestAssertException failure(String message) {
        // Only the test itself knows which of its ticks this is.
        return new GameTestAssertException(Component.literal(message), 0);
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
            MockClient.this.sentBackTo = packet.change().position();
            MockClient.this.timesSentBack.incrementAndGet();
            MockClient.this.send(confirmationOf(packet));
        }

        private void record(Object message) {
            if (message instanceof ClientboundBundlePacket bundle) {
                bundle.subPackets().forEach(this::handle);
            } else if (message instanceof ClientboundCustomPayloadPacket custom && custom.payload() instanceof ClaimResultPayload result) {
                MockClient.this.received.add(result);
            } else if (isInteresting(message)) {
                MockClient.this.received.add(message);
            }
        }

        private static boolean isInteresting(Object message) {
            return message instanceof ClientboundContainerSetContentPacket
                    || message instanceof ClientboundContainerSetSlotPacket
                    || message instanceof ClientboundSetPlayerInventoryPacket
                    || message instanceof ClientboundBlockUpdatePacket
                    || message instanceof ClientboundBlockChangedAckPacket
                    || message instanceof ClientboundMoveEntityPacket
                    || message instanceof ClientboundEntityPositionSyncPacket
                    || message instanceof ClientboundTeleportEntityPacket
                    || message instanceof ClientboundPlayerPositionPacket;
        }
    }
}
