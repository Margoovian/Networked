package dev.networked.selftest;

import dev.networked.common.protocol.ClaimStatus;
import dev.networked.server.ServerConfig;
import dev.networked.server.lane.PlayerLane;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.function.Consumer;
import java.util.stream.IntStream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundBlockChangedAckPacket;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundMoveEntityPacket;
import net.minecraft.network.protocol.game.ClientboundTeleportEntityPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket.Action;
import net.minecraft.network.protocol.game.ServerboundSwingPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Life on board of a moving ship made by Sable, the physics mod under Create Aeronautics. Only registered when Sable is
 * loaded. Each test has its own batch, since they slow the whole server down.
 */
@PrefixGameTestTemplate(false)
public final class ShipTests {
    private static final String NETWORKED = "networkedselftest";
    private static final Vec3 FAST = new Vec3(8, 0, 0);
    private static final int TICKS = 20;
    /** As sent by the client, which stands on the raft in its middle. */
    private static final Vec3 MIDDLE = new Vec3(4.5, 1, 4.5);

    /** A ship with an armor stand that ticks before any player, so that things can happen in the middle of a tick. */
    static final class Voyage {
        final GameTestHelper h;
        final Ship ship;
        final Entity stand;
        final List<MockClient> crew = new ArrayList<>();
        Runnable midTick = () -> {};
        private final Consumer<EntityTickEvent.Post> listener;

        Voyage(GameTestHelper h, Vec3 speed) {
            this.h = h;
            this.ship = new Ship(h, speed);
            this.stand = EntityType.ARMOR_STAND.create(h.getLevel());
            this.stand.setPos(this.ship.inWorld(this.ship.aboard(1.5, 1.01, 1.5)));
            h.getLevel().addFreshEntity(this.stand);
            this.listener = event -> {
                if (event.getEntity() == this.stand) {
                    this.midTick.run();
                }
            };
            NeoForge.EVENT_BUS.addListener(EntityTickEvent.Post.class, this.listener);
        }

        MockClient join(String name, Vec3 onRaft) {
            MockClient c = new MockClient(this.h.getLevel(), name, this.ship.inWorld(this.ship.aboard(onRaft.x, onRaft.y, onRaft.z)));
            this.crew.add(c);
            c.letServerTick();
            // Twice, or the server thinks that the player is still falling, and kicks them for flying after 80 ticks.
            c.sendMove(this.ship.aboard(onRaft.x, onRaft.y, onRaft.z));
            c.sendMove(this.ship.aboard(onRaft.x, onRaft.y, onRaft.z));
            c.awaitNetwork();
            return c;
        }

        Vec3 onRaft(Entity entity) {
            return this.ship.onRaft(entity.position());
        }

        void end() {
            NeoForge.EVENT_BUS.unregister(this.listener);
            PlayerLane.useEverySafePoint(false);
            this.crew.forEach(MockClient::leave);
            this.stand.discard();
            this.h.getLevel().getEntitiesOfClass(ItemEntity.class, this.around()).forEach(Entity::discard);
            this.ship.remove();
        }

        AABB around() {
            return this.ship.surroundings();
        }
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void assertClose(GameTestHelper h, Vec3 expected, Vec3 actual, String what) {
        double off = actual.subtract(expected).horizontalDistance();
        h.assertTrue(off < 0.05, "%s is %.2f blocks away from where it should be on the ship".formatted(what, off));
    }

    /** Whoever stands still sends nothing, so only the server moves them along. Networked's additional ticks must not. */
    private static void standStill(GameTestHelper h, boolean networked, double radiansPerSecond, boolean riding) {
        Voyage v = new Voyage(h, FAST);
        v.ship.radiansPerSecond = radiansPerSecond;
        MockClient c = v.join("passenger", riding ? new Vec3(1.5, 1, 1.5) : new Vec3(6.5, 1, 6.5));
        Vec3[] place = new Vec3[1];
        int[] ticks = new int[1];
        double[] worst = new double[1];
        var sequence = h.startSequence().thenIdle(20).thenExecute(() -> {
            ServerConfig.REAL_TIME_PLAYERS.set(networked);
            h.assertTrue(!riding || c.player.startRiding(v.stand, true), "Could not get on");
            place[0] = v.onRaft(riding ? v.stand : c.player);
            v.midTick = () -> sleep(150);
            ticks[0] = c.player.tickCount;
        });
        for (int i = 0; i < TICKS; i++) {
            sequence.thenExecuteAfter(1, () -> {
                h.assertTrue(v.ship.travelledPerTick() > 0.3, "The ship is not moving: " + v.ship.travelledPerTick());
                worst[0] = Math.max(worst[0], v.onRaft(c.player).subtract(place[0]).horizontalDistance());
            });
        }
        sequence.thenExecute(() -> {
            ServerConfig.REAL_TIME_PLAYERS.set(true);
            h.assertTrue(!c.player.hasDisconnected(), "The player was kicked");
            int got = c.player.tickCount - ticks[0];
            String where = "to %s, with the stand at %s".formatted(v.onRaft(c.player), v.onRaft(v.stand));
            v.end();
            h.assertTrue(networked ? got > TICKS * 3 / 2 : got <= TICKS + 1, "The player got " + got + " ticks in " + TICKS);
            h.assertTrue(worst[0] < 0.05, "The player drifted %.2f blocks on the ship, %s".formatted(worst[0], where));
        }).thenSucceed();
    }

    @GameTest(templateNamespace = NETWORKED, template = "empty", batch = "ship1", timeoutTicks = 200)
    public static void standingStillOnAShip(GameTestHelper h) {
        standStill(h, true, 0, false);
    }

    @GameTest(templateNamespace = NETWORKED, template = "empty", batch = "ship9", timeoutTicks = 200)
    public static void standingStillOnATurningShip(GameTestHelper h) {
        standStill(h, true, 1, false);
    }

    @GameTest(templateNamespace = NETWORKED, template = "empty", batch = "ship11", timeoutTicks = 200)
    public static void ridingSomethingOnAShipWithoutNetworked(GameTestHelper h) {
        standStill(h, false, 0, true);
    }

    /** As in a seat, except that Create's seats belong to the ship. */
    @GameTest(templateNamespace = NETWORKED, template = "empty", batch = "ship10", timeoutTicks = 200)
    public static void ridingSomethingOnAShip(GameTestHelper h) {
        standStill(h, true, 0, true);
    }

    /** Shows that the test above measures Networked and not Sable. */
    @GameTest(templateNamespace = NETWORKED, template = "empty", batch = "ship2", timeoutTicks = 200)
    public static void standingStillOnAShipWithoutNetworked(GameTestHelper h) {
        standStill(h, false, 1, false);
    }

    /** The packet already says where the player is on the ship's new place, so the player's tick must not add the way again. */
    @GameTest(templateNamespace = NETWORKED, template = "empty", batch = "ship3", timeoutTicks = 200)
    public static void walkingOnAShipInTheMiddleOfATick(GameTestHelper h) {
        Voyage v = new Voyage(h, FAST);
        MockClient c = v.join("walker", MIDDLE);
        int[] steps = new int[1];
        var sequence = h.startSequence().thenIdle(20).thenExecute(() -> {
            PlayerLane.useEverySafePoint(true);
            v.midTick = () -> {
                steps[0]++;
                c.sendMove(v.ship.aboard(3 + steps[0] * 0.1, 1, 4.5));
                c.awaitNetwork();
            };
        });
        for (int i = 0; i < TICKS; i++) {
            sequence.thenExecuteAfter(1, () -> assertClose(h, new Vec3(3 + steps[0] * 0.1, 1, 4.5), v.onRaft(c.player), "The player"));
        }
        sequence.thenExecute(v::end).thenSucceed();
    }

    /** On the answer, the client drops its own guess. If the block comes later, the old one shows up again. */
    @GameTest(templateNamespace = NETWORKED, template = "empty", batch = "ship4", timeoutTicks = 200)
    public static void blockArrivesBeforeTheAnswer(GameTestHelper h) {
        Voyage v = new Voyage(h, FAST);
        MockClient c = v.join("pilot", MIDDLE);
        v.ship.set(5, 1, 5, Blocks.TORCH.defaultBlockState());
        BlockPos torch = v.ship.block(5, 1, 5);
        h.startSequence().thenIdle(20).thenExecute(() -> {
            c.received.clear();
            c.send(new ServerboundPlayerActionPacket(Action.START_DESTROY_BLOCK, torch, Direction.UP, 7));
            c.awaitNetwork();
            PlayerLane.useEverySafePoint(true);
            PlayerLane.safePoint(h.getLevel());
            List<Object> answers = c.received.stream()
                    .filter(p -> p instanceof ClientboundBlockUpdatePacket u && u.getPos().equals(torch) || p instanceof ClientboundBlockChangedAckPacket).toList();
            boolean gone = v.ship.get(5, 1, 5).isAir();
            v.end();
            h.assertTrue(gone, "The torch should be gone");
            h.assertTrue(answers.size() == 2 && answers.getFirst() instanceof ClientboundBlockUpdatePacket
                    && answers.getLast() instanceof ClientboundBlockChangedAckPacket, "Block first, then the answer: " + answers);
        }).thenSucceed();
    }

    /** Others see the armor stand in the ship's coordinates, where it never moves. */
    @GameTest(templateNamespace = NETWORKED, template = "empty", batch = "ship5", timeoutTicks = 200)
    public static void nothingOnBoardJittersWhenSomeoneActs(GameTestHelper h) {
        Voyage v = new Voyage(h, FAST);
        MockClient actor = v.join("actor", MIDDLE);
        MockClient watcher = v.join("watcher", new Vec3(6.5, 1, 4.5));
        h.startSequence().thenIdle(20).thenExecute(() -> {
            watcher.received.clear();
            PlayerLane.useEverySafePoint(true);
            v.midTick = () -> {
                v.stand.hasImpulse = true; // Has news
                actor.player.hasImpulse = true;
                actor.send(new ServerboundSwingPacket(InteractionHand.MAIN_HAND));
                actor.awaitNetwork();
            };
        }).thenIdle(TICKS).thenExecute(() -> {
            List<Integer> ids = List.of(v.stand.getId(), actor.player.getId());
            double[] most = new double[1];
            int[] teleports = new int[1];
            for (Object packet : watcher.received) {
                if (packet instanceof ClientboundMoveEntityPacket move && move.hasPosition() && ids.stream().anyMatch(id -> move.getEntity(h.getLevel()) == h.getLevel().getEntity(id))) {
                    most[0] = Math.max(most[0], new Vec3(move.getXa(), 0, move.getZa()).length() / 4096);
                } else if (packet instanceof ClientboundTeleportEntityPacket jump && ids.contains(jump.getId())) {
                    Vec3 at = new Vec3(jump.getX(), jump.getY(), jump.getZ()).subtract(v.ship.aboard(0, 0, 0));
                    Vec3 right = jump.getId() == v.stand.getId() ? new Vec3(1.5, 1, 1.5) : MIDDLE;
                    most[0] = Math.max(most[0], at.subtract(right).horizontalDistance());
                    teleports[0]++;
                }
            }
            v.end();
            h.assertTrue(most[0] < 0.05, "Something was shown %.2f blocks away from its place (%d teleports)".formatted(most[0], teleports[0]));
        }).thenSucceed();
    }

    /** The player is where the ship is now, and the item may not have been moved along yet. */
    @GameTest(templateNamespace = NETWORKED, template = "empty", batch = "ship6", timeoutTicks = 400)
    public static void pickingUpItemsOnAFastShip(GameTestHelper h) {
        Voyage v = new Voyage(h, new Vec3(16, 0, 0));
        MockClient c = v.join("collector", MIDDLE);
        ItemEntity[] item = new ItemEntity[1];
        var sequence = h.startSequence().thenIdle(20).thenExecute(() -> PlayerLane.useEverySafePoint(true));
        for (int i = 0; i < 5; i++) {
            int round = i;
            sequence.thenExecute(() -> {
                Vec3 at = v.ship.inWorld(v.ship.aboard(7.5, 1.01, 7.5));
                item[0] = new ItemEntity(h.getLevel(), at.x, at.y, at.z, new ItemStack(Items.DIAMOND), 0, 0, 0);
                item[0].setNoPickUpDelay();
                h.getLevel().addFreshEntity(item[0]);
            }).thenIdle(3).thenExecute(() -> {
                // Vanilla's reach is 1.4, and Networked allows 0.5 more. So only a claim can get it.
                item[0].setPos(v.ship.inWorld(v.ship.aboard(4.5 + (round % 2 == 0 ? 1.6 : -1.6), 1.01, 4.5)));
                c.received.clear();
                v.midTick = () -> {
                    v.midTick = () -> {};
                    c.sendMove(v.ship.aboard(4.5, 1, 4.5));
                    c.sendClaim(item[0]);
                    c.awaitNetwork();
                };
            }).thenIdle(2).thenExecute(() -> h.assertTrue(c.answers().equals(List.of(ClaimStatus.GRANTED, ClaimStatus.COMMITTED)) && c.count(Items.DIAMOND) == round + 1,
                    "Round " + round + ": " + c.answers() + ", has " + c.count(Items.DIAMOND) + ", item at " + v.onRaft(item[0]) + ", player at " + v.onRaft(c.player)));
        }
        sequence.thenExecute(v::end).thenSucceed();
    }

    /** Dirt takes 750 ms by hand. The server is far too slow to count ticks. */
    @GameTest(templateNamespace = NETWORKED, template = "empty", batch = "ship7", timeoutTicks = 200)
    public static void miningOnAShipTakesRealTime(GameTestHelper h) {
        Voyage v = new Voyage(h, FAST);
        MockClient c = v.join("miner", MIDDLE);
        v.ship.set(6, 1, 4, Blocks.DIRT.defaultBlockState());
        BlockPos dirt = v.ship.block(6, 1, 4);
        long[] start = new long[1];
        h.startSequence().thenIdle(20).thenExecute(() -> {
            PlayerLane.useEverySafePoint(true);
            v.midTick = () -> sleep(200);
            start[0] = System.nanoTime();
            c.send(new ServerboundPlayerActionPacket(Action.START_DESTROY_BLOCK, dirt, Direction.UP, 1));
        }).thenIdle(3).thenExecute(() -> {
            sleep(Math.max(0, 740 - (System.nanoTime() - start[0]) / 1_000_000));
            c.send(new ServerboundPlayerActionPacket(Action.STOP_DESTROY_BLOCK, dirt, Direction.UP, 2));
            c.awaitNetwork();
        }).thenIdle(2).thenExecute(() -> {
            boolean gone = v.ship.get(6, 1, 4).isAir();
            int dropped = h.getLevel().getEntitiesOfClass(ItemEntity.class, v.around(), e -> e.getItem().is(Items.DIRT)).size() + c.count(Items.DIRT);
            long millis = (System.nanoTime() - start[0]) / 1_000_000;
            v.end();
            h.assertTrue(gone && dropped == 1, "After " + millis + " ms, gone: " + gone + ", dropped: " + dropped);
        }).thenSucceed();
    }

    /** As {@link LaneGameTests#nothingIsLostUnderStress}, on a ship. */
    @GameTest(templateNamespace = NETWORKED, template = "empty", batch = "ship8", timeoutTicks = 400)
    public static void nothingIsLostOnAShip(GameTestHelper h) {
        Voyage v = new Voyage(h, new Vec3(3, 0, 0));
        List<MockClient> players = IntStream.range(0, 4).mapToObj(i -> v.join("sailor" + i, new Vec3(3.5 + i % 2 * 2, 1, 3.5 + i / 2 * 2))).toList();
        players.forEach(c -> c.player.getInventory().setItem(0, new ItemStack(Items.DIRT, 64)));
        Random random = new Random(42);
        int[] thrown = new int[1];
        PlayerLane.useEverySafePoint(true);
        var sequence = h.startSequence();
        for (int tick = 0; tick < 150; tick++) {
            sequence.thenExecuteAfter(1, () -> {
                players.forEach(c -> IntStream.range(0, 4).forEach(i -> act(v, c, random)));
                int held = players.stream().mapToInt(c -> c.count(Items.DIRT)).sum();
                int lying = items(v).stream().mapToInt(e -> e.getItem().getCount()).sum();
                thrown[0] += held < 256 ? 1 : 0;
                if (held + lying != 256) {
                    v.end();
                    h.fail("There are " + held + " + " + lying + " dirt instead of 256");
                }
            });
        }
        sequence.thenExecute(() -> {
            v.end();
            h.assertTrue(thrown[0] > 75, "Hardly anything happened");
        }).thenSucceed();
    }

    private static List<ItemEntity> items(Voyage v) {
        return v.h.getLevel().getEntitiesOfClass(ItemEntity.class, v.around(), e -> e.isAlive() && e.getItem().is(Items.DIRT));
    }

    private static void act(Voyage v, MockClient c, Random random) {
        Packet<?> drop = new ServerboundPlayerActionPacket(Action.DROP_ITEM, BlockPos.ZERO, Direction.DOWN);
        switch (random.nextInt(3)) {
            case 0 -> c.send(drop);
            case 1 -> c.sendMove(v.ship.aboard(3 + random.nextDouble() * 3, 1, 3 + random.nextDouble() * 3));
            default -> {
                List<ItemEntity> items = items(v);
                if (!items.isEmpty()) {
                    c.sendClaim(items.get(random.nextInt(items.size())));
                }
            }
        }
    }
}
