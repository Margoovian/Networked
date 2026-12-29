package dev.networked.selftest;

import com.mojang.authlib.GameProfile;
import dev.networked.common.protocol.ClaimItemPayload;
import dev.networked.common.protocol.ClaimResultPayload;
import dev.networked.common.protocol.ClaimStatus;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelOutboundHandlerAdapter;
import io.netty.channel.ChannelPromise;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.ClientboundKeepAlivePacket;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.ServerboundKeepAlivePacket;
import net.minecraft.network.protocol.game.ClientboundBlockChangedAckPacket;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundBundlePacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.network.protocol.game.ClientboundMoveEntityPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ClientboundTeleportEntityPacket;
import net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;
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

    final ServerPlayer player;
    private final EmbeddedChannel channel;
    private final Connection connection = new Connection(PacketFlow.SERVERBOUND);
    final List<Object> received = new CopyOnWriteArrayList<>();
    private final ExecutorService networkThread;
    private int lastClaimId;
    /** Bots run for a long time and nobody reads what they were sent. */
    private volatile boolean remember = true;
    /** Where the server put a bot that it did not believe, until the bot has noticed. */
    volatile Vec3 sentBackTo;
    final AtomicInteger timesSentBack = new AtomicInteger();

    MockClient(ServerLevel level, String name, Vec3 position) {
        CommonListenerCookie cookie = CommonListenerCookie.createInitial(new GameProfile(UUID.randomUUID(), name), false);
        this.networkThread = Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon().name("Mock network " + name).factory());
        this.player = new ServerPlayer(level.getServer(), level, cookie.gameProfile(), cookie.clientInformation());
        this.channel = new EmbeddedChannel(this.connection);
        this.channel.pipeline().addFirst(new Recorder());
        negotiate(this.connection);
        level.getServer().getPlayerList().placeNewPlayer(this.connection, this.player, cookie);
        this.player.setGameMode(GameType.SURVIVAL);
        this.teleport(position);
    }

    /**
     * Pretends that the client has every mod the server has. Otherwise {@code hasChannel} is false, and mods that expect
     * their client half fail when the player joins.
     */
    static void negotiate(Connection connection) {
        NetworkRegistry.configureMockConnection(connection);
    }

    /** Moves the player from the server's side. The client confirms at once, so its own movement keeps working. */
    void teleport(Vec3 position) {
        this.player.connection.teleport(position.x, position.y, position.z, 0.0F, 0.0F);
        this.received.stream().filter(ClientboundPlayerPositionPacket.class::isInstance).map(ClientboundPlayerPositionPacket.class::cast)
                .reduce((first, second) -> second)
                .ifPresent(packet -> this.player.connection.handleAcceptTeleportPacket(new ServerboundAcceptTeleportationPacket(packet.getId())));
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
        } catch (Exception e) {
            throw new GameTestAssertException("The network thread is stuck: " + e);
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
                } catch (Exception e) {
                    throw new IllegalStateException(e);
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
            throw new GameTestAssertException("The claim never ended. Answers: " + answers);
        }
        return answers.getLast();
    }

    /** How many of an item the server really put in the inventory. */
    int count(Item item) {
        return this.player.getInventory().countItem(item);
    }

    /** How many of an item this client had been told about when it received the last answer to its latest claim. */
    int countKnownAtLastAnswer(Item item) {
        int end = this.received.lastIndexOf(this.results().getLast());
        Map<Integer, ItemStack> slots = new HashMap<>();
        for (Object packet : this.received.subList(0, end)) {
            if (packet instanceof ClientboundContainerSetContentPacket all && all.getContainerId() == 0) {
                for (int slot = 0; slot < all.getItems().size(); slot++) {
                    slots.put(slot, all.getItems().get(slot));
                }
            } else if (packet instanceof ClientboundContainerSetSlotPacket one && one.getContainerId() == 0) {
                slots.put(one.getSlot(), one.getItem());
            } else if (packet instanceof ClientboundContainerSetSlotPacket one && one.getContainerId() == ClientboundContainerSetSlotPacket.PLAYER_INVENTORY) {
                // This form numbers the hotbar from 0. The inventory menu numbers it from 36.
                slots.put(one.getSlot() < 9 ? one.getSlot() + 36 : one.getSlot(), one.getItem());
            }
        }
        return slots.values().stream().filter(stack -> stack.is(item)).mapToInt(ItemStack::getCount).sum();
    }

    private List<ClaimResultPayload> results() {
        return this.received.stream().filter(ClaimResultPayload.class::isInstance).map(ClaimResultPayload.class::cast)
                .filter(result -> result.claimId() == this.lastClaimId).toList();
    }

    private Packet<?> nextClaim(ItemEntity item) {
        return new ServerboundCustomPayloadPacket(new ClaimItemPayload(++this.lastClaimId, item.getId()));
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
            this.record(message);
            promise.trySuccess();
        }

        @Override
        public void flush(ChannelHandlerContext context) {}

        private void record(Object message) {
            if (message instanceof ClientboundKeepAlivePacket alive) {
                MockClient.this.send(new ServerboundKeepAlivePacket(alive.getId()));
            }
            if (!MockClient.this.remember) {
                if (message instanceof ClientboundPlayerPositionPacket packet) {
                    MockClient.this.sentBackTo = new Vec3(packet.getX(), packet.getY(), packet.getZ());
                    MockClient.this.timesSentBack.incrementAndGet();
                    MockClient.this.send(new ServerboundAcceptTeleportationPacket(packet.getId()));
                }
                return;
            }
            if (message instanceof ClientboundBundlePacket bundle) {
                bundle.subPackets().forEach(this::record);
            } else if (message instanceof ClientboundCustomPayloadPacket custom && custom.payload() instanceof ClaimResultPayload result) {
                MockClient.this.received.add(result);
            } else if (message instanceof ClientboundContainerSetContentPacket
                    || message instanceof ClientboundContainerSetSlotPacket
                    || message instanceof ClientboundBlockUpdatePacket
                    || message instanceof ClientboundBlockChangedAckPacket
                    || message instanceof ClientboundMoveEntityPacket
                    || message instanceof ClientboundTeleportEntityPacket
                    || message instanceof ClientboundPlayerPositionPacket) {
                MockClient.this.received.add(message);
            }
        }
    }
}
