package dev.networked.selftest;

import dev.networked.common.protocol.ClaimStatus;
import dev.networked.server.ServerConfig;
import dev.networked.server.lane.PlayerLane;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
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
import net.minecraft.world.level.Level;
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
    private static final int TICKS = 20;
    private static final long NANOS_PER_MILLI = 1_000_000L;

    /** In blocks. */
    private static final double TOLERANCE = 0.05;

    /** Move packets measure distances in steps of 1/4096 of a block. */
    private static final double MOVE_STEPS_PER_BLOCK = 4096;

    /** In blocks per second. */
    private static final Vec3 FAST = new Vec3(8, 0, 0);

    /** As sent by the client, which stands on the raft in its middle. */
    private static final Vec3 MIDDLE = new Vec3(4.5, 1, 4.5);

    /** Where the armor stand is on the raft. */
    private static final Vec3 STAND_PLACE = new Vec3(1.5, 1, 1.5);

    private static final int DIRT_PER_PLAYER = 64;

    /** A ship with an armor stand that ticks before any player, so that things can happen in the middle of a tick. */
    static final class Voyage {
        final GameTestHelper helper;
        final Ship ship;
        final Entity stand;
        final List<MockClient> crew = new ArrayList<>();

        Runnable midTick = () -> {};
        private final Consumer<EntityTickEvent.Post> listener;

        Voyage(GameTestHelper helper, Vec3 speed) {
            this.helper = helper;
            this.ship = new Ship(helper, speed);

            this.stand = EntityType.ARMOR_STAND.create(helper.getLevel());
            this.stand.setPos(this.ship.inWorld(this.ship.aboard(1.5, 1.01, 1.5)));
            helper.getLevel().addFreshEntity(this.stand);

            this.listener = event -> {
                if (event.getEntity() == this.stand) {
                    this.midTick.run();
                }
            };
            NeoForge.EVENT_BUS.addListener(EntityTickEvent.Post.class, this.listener);
        }

        MockClient join(String name, Vec3 onRaft) {
            Vec3 aboard = this.ship.aboard(onRaft.x, onRaft.y, onRaft.z);
            MockClient client = new MockClient(this.helper.getLevel(), name, this.ship.inWorld(aboard));
            this.crew.add(client);
            client.letServerTick();

            // Twice, or the server thinks that the player is still falling, and kicks them for flying after 80 ticks.
            client.sendMove(aboard);
            client.sendMove(aboard);
            client.awaitNetwork();

            return client;
        }

        Vec3 onRaft(Entity entity) {
            return this.ship.onRaft(entity.position());
        }

        void end() {
            NeoForge.EVENT_BUS.unregister(this.listener);
            PlayerLane.useEverySafePoint(false);

            this.crew.forEach(MockClient::leave);
            this.stand.discard();
            this.helper.getLevel().getEntitiesOfClass(ItemEntity.class, this.around()).forEach(Entity::discard);
            this.ship.remove();
        }

        AABB around() {
            return this.ship.surroundings();
        }
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static void assertClose(GameTestHelper helper, Vec3 expected, Vec3 actual, String what) {
        double distance = actual.subtract(expected).horizontalDistance();
        helper.assertTrue(distance < TOLERANCE, "%s is %.2f blocks away from where it should be on the ship".formatted(what, distance));
    }

    /** Whoever stands still sends nothing, so only the server moves them along. Networked's additional ticks must not. */
    private static void standStill(GameTestHelper helper, boolean networked, double radiansPerSecond, boolean riding) {
        Voyage voyage = new Voyage(helper, FAST);
        voyage.ship.radiansPerSecond = radiansPerSecond;
        MockClient passenger = voyage.join("passenger", riding ? STAND_PLACE : new Vec3(6.5, 1, 6.5));

        Vec3[] startPlace = new Vec3[1];
        int[] startTick = new int[1];
        double[] worstDrift = new double[1];

        var sequence = helper.startSequence()
                .thenIdle(20)
                .thenExecute(() -> {
                    ServerConfig.REAL_TIME_PLAYERS.set(networked);

                    if (riding) {
                        helper.assertTrue(passenger.player.startRiding(voyage.stand, true), "Could not get on");
                    }

                    startPlace[0] = voyage.onRaft(riding ? voyage.stand : passenger.player);
                    voyage.midTick = () -> sleep(150);
                    startTick[0] = passenger.player.tickCount;
                });

        for (int i = 0; i < TICKS; i++) {
            sequence.thenExecuteAfter(1, () -> {
                double travelled = voyage.ship.travelledPerTick();
                helper.assertTrue(travelled > 0.3, "The ship is not moving: " + travelled);

                double drift = voyage.onRaft(passenger.player).subtract(startPlace[0]).horizontalDistance();
                worstDrift[0] = Math.max(worstDrift[0], drift);
            });
        }

        sequence
                .thenExecute(() -> {
                    ServerConfig.REAL_TIME_PLAYERS.set(true);
                    helper.assertTrue(!passenger.player.hasDisconnected(), "The player was kicked");

                    int ticks = passenger.player.tickCount - startTick[0];
                    boolean expectedTicks = networked ? ticks > TICKS * 3 / 2 : ticks <= TICKS + 1;
                    String where = "to %s, with the stand at %s".formatted(voyage.onRaft(passenger.player), voyage.onRaft(voyage.stand));
                    voyage.end();

                    helper.assertTrue(expectedTicks, "The player got " + ticks + " ticks in " + TICKS);
                    helper.assertTrue(worstDrift[0] < TOLERANCE,
                            "The player drifted %.2f blocks on the ship, %s".formatted(worstDrift[0], where));
                })
                .thenSucceed();
    }

    @GameTest(templateNamespace = NETWORKED, template = "empty", batch = "ship1", timeoutTicks = 200)
    public static void standingStillOnAShip(GameTestHelper helper) {
        standStill(helper, true, 0, false);
    }

    @GameTest(templateNamespace = NETWORKED, template = "empty", batch = "ship9", timeoutTicks = 200)
    public static void standingStillOnATurningShip(GameTestHelper helper) {
        standStill(helper, true, 1, false);
    }

    @GameTest(templateNamespace = NETWORKED, template = "empty", batch = "ship11", timeoutTicks = 200)
    public static void ridingSomethingOnAShipWithoutNetworked(GameTestHelper helper) {
        standStill(helper, false, 0, true);
    }

    /** As in a seat, except that Create's seats belong to the ship. */
    @GameTest(templateNamespace = NETWORKED, template = "empty", batch = "ship10", timeoutTicks = 200)
    public static void ridingSomethingOnAShip(GameTestHelper helper) {
        standStill(helper, true, 0, true);
    }

    /** Shows that the turning test above measures Networked and not Sable. */
    @GameTest(templateNamespace = NETWORKED, template = "empty", batch = "ship2", timeoutTicks = 200)
    public static void standingStillOnAShipWithoutNetworked(GameTestHelper helper) {
        standStill(helper, false, 1, false);
    }

    /** The packet already says where the player is on the ship's new place, so the player's tick must not add the way again. */
    @GameTest(templateNamespace = NETWORKED, template = "empty", batch = "ship3", timeoutTicks = 200)
    public static void walkingOnAShipInTheMiddleOfATick(GameTestHelper helper) {
        Voyage voyage = new Voyage(helper, FAST);
        MockClient walker = voyage.join("walker", MIDDLE);
        int[] steps = new int[1];

        var sequence = helper.startSequence()
                .thenIdle(20)
                .thenExecute(() -> {
                    PlayerLane.useEverySafePoint(true);
                    voyage.midTick = () -> {
                        steps[0]++;
                        walker.sendMove(voyage.ship.aboard(3 + steps[0] * 0.1, 1, 4.5));
                        walker.awaitNetwork();
                    };
                });

        for (int i = 0; i < TICKS; i++) {
            sequence.thenExecuteAfter(1, () -> {
                Vec3 expected = new Vec3(3 + steps[0] * 0.1, 1, 4.5);
                assertClose(helper, expected, voyage.onRaft(walker.player), "The player");
            });
        }

        sequence
                .thenExecute(voyage::end)
                .thenSucceed();
    }

    /** On the answer, the client drops its own guess. If the block comes later, the old one shows up again. */
    @GameTest(templateNamespace = NETWORKED, template = "empty", batch = "ship4", timeoutTicks = 200)
    public static void blockArrivesBeforeTheAnswer(GameTestHelper helper) {
        Voyage voyage = new Voyage(helper, FAST);
        MockClient pilot = voyage.join("pilot", MIDDLE);
        voyage.ship.set(5, 1, 5, Blocks.TORCH.defaultBlockState());
        BlockPos torch = voyage.ship.block(5, 1, 5);

        helper.startSequence()
                .thenIdle(20)
                .thenExecute(() -> {
                    pilot.received.clear();
                    pilot.send(new ServerboundPlayerActionPacket(Action.START_DESTROY_BLOCK, torch, Direction.UP, 7));
                    pilot.awaitNetwork();
                    PlayerLane.useEverySafePoint(true);
                    PlayerLane.safePoint(helper.getLevel());

                    List<Object> answers = pilot.received.stream().filter(packet -> isUpdateOrAnswer(packet, torch)).toList();
                    boolean gone = voyage.ship.get(5, 1, 5).isAir();
                    voyage.end();

                    helper.assertTrue(gone, "The torch should be gone");
                    boolean blockFirst = answers.size() == 2
                            && answers.getFirst() instanceof ClientboundBlockUpdatePacket
                            && answers.getLast() instanceof ClientboundBlockChangedAckPacket;
                    helper.assertTrue(blockFirst, "Block first, then the answer: " + answers);
                })
                .thenSucceed();
    }

    private static boolean isUpdateOrAnswer(Object packet, BlockPos position) {
        if (packet instanceof ClientboundBlockUpdatePacket update) {
            return update.getPos().equals(position);
        }

        return packet instanceof ClientboundBlockChangedAckPacket;
    }

    /** Others see the armor stand in the ship's coordinates, where it never moves. */
    @GameTest(templateNamespace = NETWORKED, template = "empty", batch = "ship5", timeoutTicks = 200)
    public static void nothingOnBoardJittersWhenSomeoneActs(GameTestHelper helper) {
        Voyage voyage = new Voyage(helper, FAST);
        MockClient actor = voyage.join("actor", MIDDLE);
        MockClient watcher = voyage.join("watcher", new Vec3(6.5, 1, 4.5));

        helper.startSequence()
                .thenIdle(20)
                .thenExecute(() -> {
                    watcher.received.clear();
                    PlayerLane.useEverySafePoint(true);
                    voyage.midTick = () -> {
                        // Makes the server send news about both.
                        voyage.stand.hasImpulse = true;
                        actor.player.hasImpulse = true;
                        actor.send(new ServerboundSwingPacket(InteractionHand.MAIN_HAND));
                        actor.awaitNetwork();
                    };
                })
                .thenIdle(TICKS)
                .thenExecute(() -> assertNothingJittered(voyage, actor, watcher))
                .thenSucceed();
    }

    /** Ends the voyage, and checks what the watcher was told about the armor stand and the actor. */
    private static void assertNothingJittered(Voyage voyage, MockClient actor, MockClient watcher) {
        List<Integer> ids = List.of(voyage.stand.getId(), actor.player.getId());
        double worst = 0;
        int teleports = 0;

        for (Object packet : watcher.received) {
            if (packet instanceof ClientboundMoveEntityPacket move && move.hasPosition() && isAboutAny(ids, move, voyage.helper.getLevel())) {
                Vec3 step = new Vec3(move.getXa(), 0, move.getZa());
                worst = Math.max(worst, step.length() / MOVE_STEPS_PER_BLOCK);
            } else if (packet instanceof ClientboundTeleportEntityPacket jump && ids.contains(jump.getId())) {
                Vec3 shown = new Vec3(jump.getX(), jump.getY(), jump.getZ()).subtract(voyage.ship.aboard(0, 0, 0));
                Vec3 expected = jump.getId() == voyage.stand.getId() ? STAND_PLACE : MIDDLE;
                worst = Math.max(worst, shown.subtract(expected).horizontalDistance());
                teleports++;
            }
        }

        voyage.end();
        voyage.helper.assertTrue(worst < TOLERANCE,
                "Something was shown %.2f blocks away from its place (%d teleports)".formatted(worst, teleports));
    }

    /** The packet does not reveal its entity id, only the entity. */
    private static boolean isAboutAny(List<Integer> ids, ClientboundMoveEntityPacket move, Level level) {
        return ids.stream().anyMatch(id -> move.getEntity(level) == level.getEntity(id));
    }

    /** The player is where the ship is now, and the item may not have been moved along yet. */
    @GameTest(templateNamespace = NETWORKED, template = "empty", batch = "ship6", timeoutTicks = 400)
    public static void pickingUpItemsOnAFastShip(GameTestHelper helper) {
        Voyage voyage = new Voyage(helper, new Vec3(16, 0, 0));
        MockClient collector = voyage.join("collector", MIDDLE);
        ItemEntity[] item = new ItemEntity[1];

        var sequence = helper.startSequence()
                .thenIdle(20)
                .thenExecute(() -> PlayerLane.useEverySafePoint(true));

        for (int i = 0; i < 5; i++) {
            int round = i;
            sequence
                    .thenExecute(() -> item[0] = dropDiamondOutOfReach(voyage))
                    .thenIdle(3)
                    .thenExecute(() -> {
                        // Vanilla's reach is 1.4, and Networked allows 0.5 more. So only a claim can get it.
                        double distance = round % 2 == 0 ? 1.6 : -1.6;
                        item[0].setPos(voyage.ship.inWorld(voyage.ship.aboard(4.5 + distance, 1.01, 4.5)));
                        collector.received.clear();
                        voyage.midTick = () -> {
                            voyage.midTick = () -> {};
                            collector.sendMove(voyage.ship.aboard(4.5, 1, 4.5));
                            collector.sendClaim(item[0]);
                            collector.awaitNetwork();
                        };
                    })
                    .thenIdle(2)
                    .thenExecute(() -> assertCollected(voyage, collector, item[0], round));
        }

        sequence
                .thenExecute(voyage::end)
                .thenSucceed();
    }

    private static ItemEntity dropDiamondOutOfReach(Voyage voyage) {
        Vec3 place = voyage.ship.inWorld(voyage.ship.aboard(7.5, 1.01, 7.5));
        ItemEntity diamond = new ItemEntity(voyage.helper.getLevel(), place.x, place.y, place.z, new ItemStack(Items.DIAMOND), 0, 0, 0);
        diamond.setNoPickUpDelay();
        voyage.helper.getLevel().addFreshEntity(diamond);
        return diamond;
    }

    private static void assertCollected(Voyage voyage, MockClient collector, ItemEntity item, int round) {
        List<ClaimStatus> answers = collector.answers();
        int diamonds = collector.count(Items.DIAMOND);
        boolean collected = answers.equals(List.of(ClaimStatus.GRANTED, ClaimStatus.COMMITTED)) && diamonds == round + 1;

        voyage.helper.assertTrue(collected, "Round " + round + ": " + answers + ", has " + diamonds
                + ", item at " + voyage.onRaft(item) + ", player at " + voyage.onRaft(collector.player));
    }

    /** Dirt takes 750 ms by hand. The server is far too slow to count ticks. */
    @GameTest(templateNamespace = NETWORKED, template = "empty", batch = "ship7", timeoutTicks = 200)
    public static void miningOnAShipTakesRealTime(GameTestHelper helper) {
        Voyage voyage = new Voyage(helper, FAST);
        MockClient miner = voyage.join("miner", MIDDLE);
        voyage.ship.set(6, 1, 4, Blocks.DIRT.defaultBlockState());
        BlockPos dirt = voyage.ship.block(6, 1, 4);
        long[] start = new long[1];

        helper.startSequence()
                .thenIdle(20)
                .thenExecute(() -> {
                    PlayerLane.useEverySafePoint(true);
                    voyage.midTick = () -> sleep(200);
                    start[0] = System.nanoTime();
                    miner.send(new ServerboundPlayerActionPacket(Action.START_DESTROY_BLOCK, dirt, Direction.UP, 1));
                })
                .thenIdle(3)
                .thenExecute(() -> {
                    // Stops just before the dirt is due, as the client may be a little early.
                    long elapsed = (System.nanoTime() - start[0]) / NANOS_PER_MILLI;
                    sleep(Math.max(0, 740 - elapsed));
                    miner.send(new ServerboundPlayerActionPacket(Action.STOP_DESTROY_BLOCK, dirt, Direction.UP, 2));
                    miner.awaitNetwork();
                })
                .thenIdle(2)
                .thenExecute(() -> {
                    boolean gone = voyage.ship.get(6, 1, 4).isAir();
                    int lying = helper.getLevel()
                            .getEntitiesOfClass(ItemEntity.class, voyage.around(), entity -> entity.getItem().is(Items.DIRT))
                            .size();
                    int dropped = lying + miner.count(Items.DIRT);
                    long millis = (System.nanoTime() - start[0]) / NANOS_PER_MILLI;
                    voyage.end();

                    helper.assertTrue(gone && dropped == 1, "After " + millis + " ms, gone: " + gone + ", dropped: " + dropped);
                })
                .thenSucceed();
    }

    /** As {@link LaneGameTests#nothingIsLostUnderStress}, on a ship. */
    @GameTest(templateNamespace = NETWORKED, template = "empty", batch = "ship8", timeoutTicks = 400)
    public static void nothingIsLostOnAShip(GameTestHelper helper) {
        Voyage voyage = new Voyage(helper, new Vec3(3, 0, 0));
        List<MockClient> players = joinFourWithDirt(voyage);
        int allDirt = players.size() * DIRT_PER_PLAYER;
        Random random = new Random(42);
        int[] ticksWithThrownDirt = new int[1];

        PlayerLane.useEverySafePoint(true);
        var sequence = helper.startSequence();

        for (int tick = 0; tick < 150; tick++) {
            sequence.thenExecuteAfter(1, () -> {
                for (MockClient player : players) {
                    for (int i = 0; i < 4; i++) {
                        act(voyage, player, random);
                    }
                }

                int held = players.stream().mapToInt(player -> player.count(Items.DIRT)).sum();
                int lying = lyingDirt(voyage).stream().mapToInt(entity -> entity.getItem().getCount()).sum();

                if (held < allDirt) {
                    ticksWithThrownDirt[0]++;
                }

                if (held + lying != allDirt) {
                    voyage.end();
                    helper.fail("There are " + held + " + " + lying + " dirt instead of " + allDirt);
                }
            });
        }

        sequence
                .thenExecute(() -> {
                    voyage.end();
                    helper.assertTrue(ticksWithThrownDirt[0] > 75, "Hardly anything happened");
                })
                .thenSucceed();
    }

    /** They stand in a square, two blocks apart. */
    private static List<MockClient> joinFourWithDirt(Voyage voyage) {
        List<MockClient> players = new ArrayList<>();

        for (int z = 0; z < 2; z++) {
            for (int x = 0; x < 2; x++) {
                players.add(voyage.join("sailor" + players.size(), new Vec3(3.5 + x * 2, 1, 3.5 + z * 2)));
            }
        }

        players.forEach(player -> player.player.getInventory().setItem(0, new ItemStack(Items.DIRT, DIRT_PER_PLAYER)));
        return players;
    }

    private static List<ItemEntity> lyingDirt(Voyage voyage) {
        return voyage.helper.getLevel().getEntitiesOfClass(ItemEntity.class, voyage.around(),
                entity -> entity.isAlive() && entity.getItem().is(Items.DIRT));
    }

    /** Throws one dirt, walks somewhere, or claims some dirt. */
    private static void act(Voyage voyage, MockClient player, Random random) {
        switch (random.nextInt(3)) {
            case 0 -> player.send(new ServerboundPlayerActionPacket(Action.DROP_ITEM, BlockPos.ZERO, Direction.DOWN));
            case 1 -> {
                double x = 3 + random.nextDouble() * 3;
                double z = 3 + random.nextDouble() * 3;
                player.sendMove(voyage.ship.aboard(x, 1, z));
            }
            default -> {
                List<ItemEntity> dirt = lyingDirt(voyage);

                if (!dirt.isEmpty()) {
                    player.sendClaim(dirt.get(random.nextInt(dirt.size())));
                }
            }
        }
    }
}
