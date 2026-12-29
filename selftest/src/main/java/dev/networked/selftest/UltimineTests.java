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
import net.minecraft.world.phys.AABB;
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

    /** Longer than the digging time. */
    private static final long WHOLE_DIG_MILLIS = 800;

    /** Half of the digging time. The server accepts it at 70 percent. */
    private static final long EARLY_MILLIS = 350;

    /** Added to the early part, this is longer than the digging time. */
    private static final long REMAINING_MILLIS = 500;

    /** The yaw that faces the vein. */
    private static final float TOWARDS_VEIN = 0;

    /** The test area has walls, and this is the only one out of reach. */
    private static final float SIDEWAYS = 90;

    private static final List<BlockPos> VEIN = BlockPos.betweenClosedStream(3, 2, 5, 5, 4, 5).map(BlockPos::immutable).toList();
    private static final BlockPos TARGET = new BlockPos(4, 3, 5);
    private static final ResourceLocation KEY = ResourceLocation.fromNamespaceAndPath("ftbultimine", "key_pressed_packet");

    /** A player with an iron pickaxe in front of the vein. */
    private record Miner(GameTestHelper helper, MockClient client, ItemStack pickaxe) {
        static Miner join(GameTestHelper helper) {
            repairArchitectury();
            BlockPos.betweenClosed(0, 1, 0, 8, 1, 8).forEach(position -> helper.setBlock(position, Blocks.STONE));
            VEIN.forEach(ore -> helper.setBlock(ore, Blocks.COAL_ORE));

            MockClient client = new MockClient(helper.getLevel(), "ultiminer", helper.absoluteVec(new Vec3(4.5, 2, 2.5)));
            client.player.setOnGround(true);
            ItemStack pickaxe = new ItemStack(Items.IRON_PICKAXE);
            client.player.getInventory().setItem(0, pickaxe);

            return new Miner(helper, client, pickaxe);
        }

        void look(float yaw) {
            this.client.send(new ServerboundMovePlayerPacket.Rot(yaw, 0, true));
        }

        void key(boolean pressed) {
            this.client.send(keyPacket(pressed));
        }

        void dig(Action action) {
            this.client.send(new ServerboundPlayerActionPacket(action, this.helper.absolutePos(TARGET), Direction.NORTH, 1));
        }

        /** Handles everything sent so far in the middle of the current tick. */
        void handle() {
            this.client.awaitNetwork();
            PlayerLane.useEverySafePoint(true);

            try {
                PlayerLane.safePoint(this.helper.getLevel());
            } finally {
                PlayerLane.useEverySafePoint(false);
            }
        }

        /** A tick, in which the head follows the body. */
        void turn() {
            this.client.vanillaTick();

            float head = this.client.player.yHeadRot;
            float body = this.client.player.getYRot();
            this.helper.assertTrue(head == body, "The head is at " + head + ", the body at " + body);
        }

        int oresLeft() {
            return (int) VEIN.stream().filter(ore -> this.helper.getBlockState(ore).is(Blocks.COAL_ORE)).count();
        }

        /** Ends the visit, and checks that each broken block gave one coal and one wear. */
        void expectBroken(int count) {
            int broken = VEIN.size() - this.oresLeft();
            int coal = this.client.count(Items.COAL) + this.coalOnTheGround();
            int wear = this.pickaxe.getDamageValue();
            this.client.leave();

            this.helper.assertTrue(broken == count && coal == count && wear == count,
                    "%d blocks broken, %d coal dropped and %d wear instead of %d".formatted(broken, coal, wear, count));
        }

        private int coalOnTheGround() {
            AABB testArea = this.helper.getBounds().inflate(2);
            return this.helper.getLevel()
                    .getEntitiesOfClass(ItemEntity.class, testArea, entity -> entity.getItem().is(Items.COAL))
                    .stream()
                    .mapToInt(entity -> entity.getItem().getCount())
                    .sum();
        }
    }

    /**
     * Architectury 13.0.12 collects packet types in a HashMap while mods load in parallel, so now and then one gets lost.
     * Ultimine then fails after each vein, with or without Networked.
     */
    static void repairArchitectury() {
        try {
            Class<?> aggregator = Class.forName("dev.architectury.impl.NetworkAggregator");
            Class<?> transformer = Class.forName("dev.architectury.networking.transformers.PacketTransformer");

            for (String name : new String[] {"SendShapePacket", "SyncUltimineTimePacket"}) {
                Class<?> packet = Class.forName("dev.ftb.mods.ftbultimine.net." + name);
                registerIfLost(aggregator, transformer, packet);
            }
        } catch (ReflectiveOperationException exception) {
            throw new IllegalStateException(exception);
        }
    }

    @SuppressWarnings("unchecked")
    private static void registerIfLost(Class<?> aggregator, Class<?> transformer, Class<?> packet) throws ReflectiveOperationException {
        ResourceLocation id = ((CustomPacketPayload.Type<?>) packet.getField("TYPE").get(null)).id();

        Map<Object, Object> codecs = (Map<Object, Object>) aggregator.getField("S2C_CODECS").get(null);
        codecs.putIfAbsent(id, packet.getField("STREAM_CODEC").get(null));

        Map<Object, Object> transformers = (Map<Object, Object>) aggregator.getField("S2C_TRANSFORMERS").get(null);
        transformers.putIfAbsent(id, transformer.getMethod("none").invoke(null));
    }

    /** Built the way Architectury sends the packets of its mods. */
    static Packet<?> keyPacket(boolean pressed) {
        CustomPacketPayload.Type<CustomPacketPayload> type = new CustomPacketPayload.Type<>(KEY);
        byte[] content = {(byte) (pressed ? 1 : 0)};

        try {
            Class<?> payloadClass = Class.forName("dev.architectury.impl.NetworkAggregator$BufCustomPacketPayload");
            Object payload = payloadClass.getConstructor(CustomPacketPayload.Type.class, byte[].class).newInstance(type, content);
            return new ServerboundCustomPayloadPacket((CustomPacketPayload) payload);
        } catch (ReflectiveOperationException exception) {
            throw new IllegalStateException(exception);
        }
    }

    static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException exception) {
            throw new IllegalStateException(exception);
        }
    }

    /** Everything arrives and is handled within one slow tick. */
    @GameTest(templateNamespace = NETWORKED, template = "empty", batch = "ultimine1", timeoutTicks = 200)
    public static void wholeVeinInTheMiddleOfATick(GameTestHelper helper) {
        Miner miner = Miner.join(helper);

        helper.startSequence()
                .thenIdle(3)
                .thenExecute(() -> {
                    miner.look(TOWARDS_VEIN);
                    miner.key(true);
                    miner.dig(Action.START_DESTROY_BLOCK);
                    miner.handle();
                    sleep(WHOLE_DIG_MILLIS);

                    miner.dig(Action.STOP_DESTROY_BLOCK);
                    miner.handle();

                    int left = miner.oresLeft();
                    helper.assertTrue(left == 0, left + " ores left at once");
                })
                .thenIdle(3)
                .thenExecute(() -> miner.expectBroken(9))
                .thenSucceed();
    }

    @GameTest(templateNamespace = NETWORKED, template = "empty", batch = "ultimine2", timeoutTicks = 200)
    public static void withoutTheKeyOnlyOneBlock(GameTestHelper helper) {
        Miner miner = Miner.join(helper);

        helper.startSequence()
                .thenIdle(3)
                .thenExecute(() -> {
                    miner.look(TOWARDS_VEIN);
                    miner.key(true);
                    miner.dig(Action.START_DESTROY_BLOCK);
                    miner.key(false);
                    miner.handle();
                    sleep(WHOLE_DIG_MILLIS);

                    miner.dig(Action.STOP_DESTROY_BLOCK);
                    miner.handle();
                })
                .thenIdle(3)
                .thenExecute(() -> miner.expectBroken(1))
                .thenSucceed();
    }

    /**
     * The client was a little early, so the server breaks the block a moment later. By then the player may look at
     * something else or have let go of the key.
     */
    private static void earlyDigStillBreaksTheVein(GameTestHelper helper, Miner miner, Runnable meanwhile) {
        helper.startSequence()
                .thenIdle(3)
                .thenExecute(() -> {
                    miner.look(TOWARDS_VEIN);
                    miner.key(true);
                    miner.dig(Action.START_DESTROY_BLOCK);
                    miner.handle();
                    sleep(EARLY_MILLIS);

                    miner.dig(Action.STOP_DESTROY_BLOCK);
                    meanwhile.run();
                    miner.handle();
                    helper.assertTrue(miner.oresLeft() == 9, "It was not early");

                    miner.turn();
                    sleep(REMAINING_MILLIS);
                    miner.client.player.gameMode.tick();
                })
                .thenIdle(3)
                .thenExecute(() -> miner.expectBroken(9))
                .thenSucceed();
    }

    @GameTest(templateNamespace = NETWORKED, template = "empty", batch = "ultimine3", timeoutTicks = 200)
    public static void earlyClientStillGetsTheVein(GameTestHelper helper) {
        earlyDigStillBreaksTheVein(helper, Miner.join(helper), () -> {});
    }

    @GameTest(templateNamespace = NETWORKED, template = "empty", batch = "ultimine4", timeoutTicks = 200)
    public static void lookingAwayStillGetsTheVein(GameTestHelper helper) {
        Miner miner = Miner.join(helper);
        earlyDigStillBreaksTheVein(helper, miner, () -> miner.look(SIDEWAYS));
    }

    @GameTest(templateNamespace = NETWORKED, template = "empty", batch = "ultimine5", timeoutTicks = 200)
    public static void lettingGoStillGetsTheVein(GameTestHelper helper) {
        Miner miner = Miner.join(helper);
        earlyDigStillBreaksTheVein(helper, miner, () -> miner.key(false));
    }

    /** A tick turns the player's head after the body. Ultimine goes by the head. */
    @GameTest(templateNamespace = NETWORKED, template = "empty", batch = "ultimine7", timeoutTicks = 200)
    public static void turningAndBreakingInOneTick(GameTestHelper helper) {
        Miner miner = Miner.join(helper);

        helper.startSequence()
                .thenIdle(3)
                .thenExecute(() -> {
                    miner.look(SIDEWAYS);
                    miner.key(true);
                    miner.dig(Action.START_DESTROY_BLOCK);
                    miner.handle();
                    miner.turn();
                    sleep(WHOLE_DIG_MILLIS);

                    miner.look(TOWARDS_VEIN);
                    miner.dig(Action.STOP_DESTROY_BLOCK);
                    miner.handle();
                })
                .thenIdle(3)
                .thenExecute(() -> miner.expectBroken(9))
                .thenSucceed();
    }

    /** What another mod does wrong while a block breaks must not stop the server, even if the block breaks a moment later. */
    @GameTest(templateNamespace = NETWORKED, template = "empty", batch = "ultimine8", timeoutTicks = 200)
    public static void errorsInOtherModsDoNotStopTheServer(GameTestHelper helper) {
        Miner miner = Miner.join(helper);
        Consumer<BlockEvent.BreakEvent> brokenMod = event -> {
            if (event.getPlayer() == miner.client.player) {
                throw new IllegalStateException("Thrown by the test");
            }
        };

        helper.startSequence()
                .thenIdle(3)
                .thenExecute(() -> {
                    miner.look(TOWARDS_VEIN);
                    miner.dig(Action.START_DESTROY_BLOCK);
                    miner.handle();
                    sleep(EARLY_MILLIS);

                    miner.dig(Action.STOP_DESTROY_BLOCK);
                    miner.handle();
                    sleep(REMAINING_MILLIS);

                    NeoForge.EVENT_BUS.addListener(BlockEvent.BreakEvent.class, brokenMod);

                    try {
                        miner.client.player.gameMode.tick();
                    } finally {
                        NeoForge.EVENT_BUS.unregister(brokenMod);
                    }
                })
                .thenIdle(3)
                .thenExecute(() -> miner.expectBroken(0))
                .thenSucceed();
    }

    /** Pressing the key for the next block must not spread to one that was finished without it. */
    @GameTest(templateNamespace = NETWORKED, template = "empty", batch = "ultimine6", timeoutTicks = 200)
    public static void keyForTheNextBlockComesTooLate(GameTestHelper helper) {
        Miner miner = Miner.join(helper);

        helper.startSequence()
                .thenIdle(3)
                .thenExecute(() -> {
                    miner.look(TOWARDS_VEIN);
                    miner.dig(Action.START_DESTROY_BLOCK);
                    miner.handle();
                    sleep(EARLY_MILLIS);

                    miner.dig(Action.STOP_DESTROY_BLOCK);
                    miner.key(true);
                    miner.handle();
                    sleep(REMAINING_MILLIS);
                    miner.client.player.gameMode.tick();
                })
                .thenIdle(3)
                .thenExecute(() -> miner.expectBroken(1))
                .thenSucceed();
    }
}
