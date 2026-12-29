package dev.networked.selftest;

import dev.networked.server.lane.PlayerLane;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket.Action;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * FTB Ultimine breaks a whole vein when the player breaks one block with a key held. Only registered when it is loaded.
 * The vein is a wall of nine coal ores, which an iron pickaxe breaks in 15 ticks each.
 */
@PrefixGameTestTemplate(false)
public final class UltimineTests {
    private static final String NETWORKED = "networkedselftest";
    /** Half of the digging time. The server accepts it at 70 percent. */
    private static final long EARLY = 350;
    /** The test area has walls, and this is the only one out of reach. */
    private static final float SIDEWAYS = 90;
    private static final List<BlockPos> VEIN = BlockPos.betweenClosedStream(3, 2, 5, 5, 4, 5).map(BlockPos::immutable).toList();
    private static final ResourceLocation KEY = ResourceLocation.fromNamespaceAndPath("ftbultimine", "key_pressed_packet");
    private static final BlockPos TARGET = new BlockPos(4, 3, 5);

    private record Miner(GameTestHelper h, MockClient client, ItemStack pickaxe) {
        static Miner join(GameTestHelper h) {
            repairArchitectury();
            BlockPos.betweenClosed(0, 1, 0, 8, 1, 8).forEach(pos -> h.setBlock(pos, Blocks.STONE));
            VEIN.forEach(pos -> h.setBlock(pos, Blocks.COAL_ORE));
            MockClient client = new MockClient(h.getLevel(), "ultiminer", h.absoluteVec(new Vec3(4.5, 2, 2.5)));
            client.player.setOnGround(true);
            ItemStack pickaxe = new ItemStack(Items.IRON_PICKAXE);
            client.player.getInventory().setItem(0, pickaxe);
            return new Miner(h, client, pickaxe);
        }

        /** Yaw 0 is towards the vein. */
        void look(float yaw) {
            this.client.send(new ServerboundMovePlayerPacket.Rot(yaw, 0, true));
        }

        void key(boolean pressed) {
            this.client.send(keyPacket(pressed));
        }

        void dig(Action action) {
            this.client.send(new ServerboundPlayerActionPacket(action, this.h.absolutePos(TARGET), Direction.NORTH, 1));
        }

        /** Handles everything sent so far in the middle of the current tick. */
        void handle() {
            this.client.awaitNetwork();
            PlayerLane.useEverySafePoint(true);
            try {
                PlayerLane.safePoint(this.h.getLevel());
            } finally {
                PlayerLane.useEverySafePoint(false);
            }
        }

        /** A tick, in which the head follows the body. */
        void turn() {
            this.client.vanillaTick();
            this.h.assertTrue(this.client.player.yHeadRot == this.client.player.getYRot(), "The head is at " + this.client.player.yHeadRot + ", the body at " + this.client.player.getYRot());
        }

        int left() {
            return (int) VEIN.stream().filter(pos -> this.h.getBlockState(pos).is(Blocks.COAL_ORE)).count();
        }

        void expectBroken(int count) {
            int left = this.left();
            int coal = this.client.count(Items.COAL) + this.h.getLevel().getEntitiesOfClass(ItemEntity.class, this.h.getBounds().inflate(2), e -> e.getItem().is(Items.COAL))
                    .stream().mapToInt(e -> e.getItem().getCount()).sum();
            int wear = this.pickaxe.getDamageValue();
            this.client.leave();
            this.h.assertTrue(VEIN.size() - left == count && coal == count && wear == count,
                    "%d blocks broken, %d coal dropped and %d wear instead of %d".formatted(VEIN.size() - left, coal, wear, count));
        }
    }

    /**
     * Architectury 13.0.12 collects packet types in a HashMap while mods load in parallel, so now and then one gets lost.
     * Ultimine then fails after each vein, with or without Networked.
     */
    @SuppressWarnings("unchecked")
    static void repairArchitectury() {
        try {
            Class<?> packets = Class.forName("dev.architectury.impl.NetworkAggregator");
            Class<?> transformer = Class.forName("dev.architectury.networking.transformers.PacketTransformer");
            for (String name : new String[] {"SendShapePacket", "SyncUltimineTimePacket"}) {
                Class<?> packet = Class.forName("dev.ftb.mods.ftbultimine.net." + name);
                ResourceLocation id = ((CustomPacketPayload.Type<?>) packet.getField("TYPE").get(null)).id();
                ((Map<Object, Object>) packets.getField("S2C_CODECS").get(null)).putIfAbsent(id, packet.getField("STREAM_CODEC").get(null));
                ((Map<Object, Object>) packets.getField("S2C_TRANSFORMERS").get(null)).putIfAbsent(id, transformer.getMethod("none").invoke(null));
            }
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    static Packet<?> keyPacket(boolean pressed) {
        try {
            // How Architectury sends the packets of its mods
            return new ServerboundCustomPayloadPacket((CustomPacketPayload)
                    Class.forName("dev.architectury.impl.NetworkAggregator$BufCustomPacketPayload").getConstructor(CustomPacketPayload.Type.class, byte[].class)
                            .newInstance(new CustomPacketPayload.Type<>(KEY), new byte[] {(byte) (pressed ? 1 : 0)}));
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Everything arrives and is handled within one slow tick. */
    @GameTest(templateNamespace = NETWORKED, template = "empty", batch = "ultimine1", timeoutTicks = 200)
    public static void wholeVeinInTheMiddleOfATick(GameTestHelper h) {
        Miner m = Miner.join(h);
        h.startSequence().thenIdle(3).thenExecute(() -> {
            m.look(0);
            m.key(true);
            m.dig(Action.START_DESTROY_BLOCK);
            m.handle();
            sleep(800);
            m.dig(Action.STOP_DESTROY_BLOCK);
            m.handle();
            h.assertTrue(m.left() == 0, m.left() + " ores left at once");
        }).thenIdle(3).thenExecute(() -> m.expectBroken(9)).thenSucceed();
    }

    @GameTest(templateNamespace = NETWORKED, template = "empty", batch = "ultimine2", timeoutTicks = 200)
    public static void withoutTheKeyOnlyOneBlock(GameTestHelper h) {
        Miner m = Miner.join(h);
        h.startSequence().thenIdle(3).thenExecute(() -> {
            m.look(0);
            m.key(true);
            m.dig(Action.START_DESTROY_BLOCK);
            m.key(false);
            m.handle();
            sleep(800);
            m.dig(Action.STOP_DESTROY_BLOCK);
            m.handle();
        }).thenIdle(3).thenExecute(() -> m.expectBroken(1)).thenSucceed();
    }

    /**
     * The client was a little early, so the server breaks the block a moment later. By then the player looks at something
     * else and has let go of the key.
     */
    private static void early(GameTestHelper h, Runnable meanwhile, Miner m) {
        h.startSequence().thenIdle(3).thenExecute(() -> {
            m.look(0);
            m.key(true);
            m.dig(Action.START_DESTROY_BLOCK);
            m.handle();
            sleep(EARLY);
            m.dig(Action.STOP_DESTROY_BLOCK);
            meanwhile.run();
            m.handle();
            h.assertTrue(m.left() == 9, "It was not early");
            m.turn();
            sleep(500);
            m.client.player.gameMode.tick();
        }).thenIdle(3).thenExecute(() -> m.expectBroken(9)).thenSucceed();
    }

    @GameTest(templateNamespace = NETWORKED, template = "empty", batch = "ultimine3", timeoutTicks = 200)
    public static void earlyClientStillGetsTheVein(GameTestHelper h) {
        early(h, () -> {}, Miner.join(h));
    }

    @GameTest(templateNamespace = NETWORKED, template = "empty", batch = "ultimine4", timeoutTicks = 200)
    public static void lookingAwayStillGetsTheVein(GameTestHelper h) {
        Miner m = Miner.join(h);
        early(h, () -> m.look(SIDEWAYS), m);
    }

    @GameTest(templateNamespace = NETWORKED, template = "empty", batch = "ultimine5", timeoutTicks = 200)
    public static void lettingGoStillGetsTheVein(GameTestHelper h) {
        Miner m = Miner.join(h);
        early(h, () -> m.key(false), m);
    }

    /** A tick turns the player's head after the body. Ultimine goes by the head. */
    @GameTest(templateNamespace = NETWORKED, template = "empty", batch = "ultimine7", timeoutTicks = 200)
    public static void turningAndBreakingInOneTick(GameTestHelper h) {
        Miner m = Miner.join(h);
        h.startSequence().thenIdle(3).thenExecute(() -> {
            m.look(SIDEWAYS);
            m.key(true);
            m.dig(Action.START_DESTROY_BLOCK);
            m.handle();
            m.turn();
            sleep(800);
            m.look(0);
            m.dig(Action.STOP_DESTROY_BLOCK);
            m.handle();
        }).thenIdle(3).thenExecute(() -> m.expectBroken(9)).thenSucceed();
    }

    /** What another mod does wrong while a block breaks must not stop the server, even if the block breaks a moment later. */
    @GameTest(templateNamespace = NETWORKED, template = "empty", batch = "ultimine8", timeoutTicks = 200)
    public static void errorsInOtherModsDoNotStopTheServer(GameTestHelper h) {
        Miner m = Miner.join(h);
        Consumer<BlockEvent.BreakEvent> broken = event -> {
            if (event.getPlayer() == m.client.player) {
                throw new IllegalStateException("Thrown by the test");
            }
        };
        h.startSequence().thenIdle(3).thenExecute(() -> {
            m.look(0);
            m.dig(Action.START_DESTROY_BLOCK);
            m.handle();
            sleep(EARLY);
            m.dig(Action.STOP_DESTROY_BLOCK);
            m.handle();
            sleep(500);
            NeoForge.EVENT_BUS.addListener(BlockEvent.BreakEvent.class, broken);
            try {
                m.client.player.gameMode.tick();
            } finally {
                NeoForge.EVENT_BUS.unregister(broken);
            }
        }).thenIdle(3).thenExecute(() -> m.expectBroken(0)).thenSucceed();
    }

    /** Pressing the key for the next block must not spread to one that was finished without it. */
    @GameTest(templateNamespace = NETWORKED, template = "empty", batch = "ultimine6", timeoutTicks = 200)
    public static void keyForTheNextBlockComesTooLate(GameTestHelper h) {
        Miner m = Miner.join(h);
        h.startSequence().thenIdle(3).thenExecute(() -> {
            m.look(0);
            m.dig(Action.START_DESTROY_BLOCK);
            m.handle();
            sleep(EARLY);
            m.dig(Action.STOP_DESTROY_BLOCK);
            m.key(true);
            m.handle();
            sleep(500);
            m.client.player.gameMode.tick();
        }).thenIdle(3).thenExecute(() -> m.expectBroken(1)).thenSucceed();
    }
}
