package dev.networked.selftest;

import static dev.networked.common.protocol.ClaimStatus.COMMITTED;
import static dev.networked.common.protocol.ClaimStatus.DENIED;
import static dev.networked.common.protocol.ClaimStatus.GRANTED;
import static dev.networked.common.protocol.ClaimStatus.REVOKED;
import static dev.networked.common.protocol.ClaimStatus.TOO_EARLY;
import static dev.networked.selftest.ClaimScene.APPROACHING;
import static dev.networked.selftest.ClaimScene.A_FEW_TICKS;
import static dev.networked.selftest.ClaimScene.CORNER;
import static dev.networked.selftest.ClaimScene.COUNT;
import static dev.networked.selftest.ClaimScene.DIRT;
import static dev.networked.selftest.ClaimScene.ITEM;
import static dev.networked.selftest.ClaimScene.UNDER_ITEM;
import static dev.networked.selftest.ClaimScene.WEST_OF_ITEM;

import dev.networked.common.protocol.ClaimResultPayload;
import dev.networked.common.protocol.ClaimStatus;
import dev.networked.server.ServerConfig;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.gametest.framework.AfterBatch;
import net.minecraft.gametest.framework.BeforeBatch;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.player.EntityItemPickupEvent;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

/**
 * Item claims, tested only from the outside: packets in, packets and world changes out.
 *
 * <p>Test code runs inside a server tick, so nothing queued for the server thread can happen until it returns. That
 * stands in for a slow tick: whatever arrives while a test is still running was not waiting for the tick loop.
 */
@GameTestHolder("networkedselftest")
@PrefixGameTestTemplate(false)
public final class ClaimGameTests {
    private static final String VANILLA = "claims_vanilla";
    private static final int ROUNDS = 200;

    /** Items look for others to merge with this often. */
    private static final int MERGE_INTERVAL_TICKS = 40;

    // Slow ticks

    /** The client walks to the item and claims it in the middle of a slow tick. */
    @GameTest(template = "empty", batch = "claims")
    public static void claimIsGrantedDuringASlowTick(GameTestHelper helper) {
        ClaimScene scene = new ClaimScene(helper, APPROACHING);

        scene
                .afterAFewTicks(() -> {
                    scene.alice.sendMove(helper.absoluteVec(WEST_OF_ITEM));

                    scene.expectFirstAnswer(scene.alice, GRANTED);
                    scene.expectNobodyHasIt();
                })
                .thenWaitUntil(() -> scene.expectAnswers(scene.alice, GRANTED, COMMITTED))
                .thenExecute(() -> {
                    scene.expectOnlyOwner(scene.alice);

                    int known = scene.alice.countKnownAtLastAnswer(DIRT);
                    GameTestExtras.assertValueEqual(known, COUNT, "items the client knew of when COMMITTED arrived");
                })
                .thenIdle(A_FEW_TICKS)
                .thenExecute(() -> {
                    scene.expectAnswers(scene.alice, GRANTED, COMMITTED);
                    scene.expectOnlyOwner(scene.alice);
                })
                .thenExecute(scene::end)
                .thenSucceed();
    }

    /** The same without claims: nothing at all happens until the slow tick is over. */
    @GameTest(template = "empty", batch = VANILLA)
    public static void vanillaMakesThePlayerWaitForTheTick(GameTestHelper helper) {
        ClaimScene scene = new ClaimScene(helper, APPROACHING);

        scene
                .afterAFewTicks(() -> {
                    scene.alice.sendMove(helper.absoluteVec(WEST_OF_ITEM));
                    scene.alice.sendClaim(scene.item);
                    sleep(200);

                    scene.expectNoGrant(scene.alice);
                    scene.expectNobodyHasIt();
                })
                .thenIdle(A_FEW_TICKS)
                .thenExecute(() -> {
                    scene.expectNoGrant(scene.alice);

                    scene.alice.vanillaTick();

                    scene.expectOnlyOwner(scene.alice);
                })
                .thenExecute(scene::end)
                .thenSucceed();
    }

    // Two players

    @GameTest(template = "empty", batch = "claims", timeoutTicks = ROUNDS * 20)
    public static void racingPlayersNeverBothGetTheItem(GameTestHelper helper) {
        ClaimScene scene = new ClaimScene(helper, WEST_OF_ITEM);
        int[] aliceWins = new int[1];
        int[] bobWins = new int[1];
        GameTestSequence sequence = helper.startSequence();

        for (int i = 0; i < ROUNDS; i++) {
            int round = i;

            sequence
                    .thenExecute(() -> {
                        // The scene comes with the item for the first round.
                        if (round > 0) {
                            scene.item = scene.drop(ITEM, COUNT);
                        }
                    })
                    .thenIdle(A_FEW_TICKS)
                    .thenExecute(() -> raceForTheItem(scene, round))
                    .thenWaitUntil(() -> expectOneCommittedWinner(scene))
                    .thenExecute(() -> {
                        GameTestExtras.assertValueEqual(scene.inWorld(), 0, "items left in round " + round);
                        scene.expectTotal(COUNT * (round + 1));

                        if (scene.alice.answers().contains(COMMITTED)) {
                            aliceWins[0]++;
                        } else {
                            bobWins[0]++;
                        }
                    });
        }

        sequence
                .thenExecute(() -> {
                    GameTestExtras.assertValueEqual(scene.alice.count(DIRT), COUNT * aliceWins[0], "items Alice won");
                    GameTestExtras.assertValueEqual(scene.bob.count(DIRT), COUNT * bobWins[0], "items Bob won");
                })
                .thenExecute(scene::end)
                .thenSucceed();
    }

    private static void raceForTheItem(ClaimScene scene, int round) {
        MockClient.sendRacingClaims(scene.item, scene.alice, scene.bob);
        ClaimStatus toldAlice = scene.alice.awaitFirstAnswer().status();
        ClaimStatus toldBob = scene.bob.awaitFirstAnswer().status();

        boolean aliceWon = toldAlice == GRANTED && toldBob == DENIED;
        boolean bobWon = toldAlice == DENIED && toldBob == GRANTED;
        scene.helper.assertTrue(aliceWon || bobWon, "Round " + round + ": Alice was told " + toldAlice + " and Bob was told " + toldBob);

        // In half of the rounds vanilla's own pickup joins in, loser first.
        if (round % 2 == 0) {
            MockClient winner = aliceWon ? scene.alice : scene.bob;
            MockClient loser = aliceWon ? scene.bob : scene.alice;
            loser.vanillaTick();
            winner.vanillaTick();
        }
    }

    private static void expectOneCommittedWinner(ClaimScene scene) {
        boolean aliceWon = scene.alice.answers().contains(GRANTED);
        MockClient winner = aliceWon ? scene.alice : scene.bob;
        MockClient loser = aliceWon ? scene.bob : scene.alice;

        scene.expectAnswers(winner, GRANTED, COMMITTED);
        scene.expectAnswers(loser, DENIED);
    }

    // Nothing else may take a claimed item

    private static final Consumer<ClaimScene> RIVAL = scene -> scene.bob.vanillaTick();

    private static final Consumer<ClaimScene> HOPPER = scene -> {
        ServerLevel level = scene.helper.getLevel();
        scene.helper.setBlock(UNDER_ITEM, Blocks.HOPPER);
        HopperBlockEntity hopper = (HopperBlockEntity) scene.helper.getBlockEntity(UNDER_ITEM);

        HopperBlockEntity.suckInItems(level, hopper);

        // The second way in: an item falling into the hopper.
        HopperBlockEntity.entityInside(level, hopper.getBlockPos(), hopper.getBlockState(), scene.item, hopper);
    };

    private static final Consumer<ClaimScene> BIGGER_STACK = scene -> {
        ItemEntity neighbour = scene.drop(ITEM.add(0, 0, 0.3), 20);

        for (ItemEntity entity : List.of(neighbour, scene.item)) {
            entity.tickCount = MERGE_INTERVAL_TICKS;
            entity.tick();
        }
    };

    @GameTest(template = "empty", batch = "claims")
    public static void rivalCannotTakeAClaimedItem(GameTestHelper helper) {
        cannotTakeClaimedItem(helper, scene -> {
            RIVAL.accept(scene);

            scene.expectNobodyHasIt();
            scene.expectFirstAnswer(scene.bob, DENIED);
        });
    }

    @GameTest(template = "empty", batch = "claims")
    public static void hopperCannotTakeAClaimedItem(GameTestHelper helper) {
        cannotTakeClaimedItem(helper, HOPPER);
    }

    @GameTest(template = "empty", batch = "claims")
    public static void claimedItemDoesNotMerge(GameTestHelper helper) {
        cannotTakeClaimedItem(helper, BIGGER_STACK);
    }

    @GameTest(template = "empty", batch = VANILLA)
    public static void vanillaRivalTakesTheItem(GameTestHelper helper) {
        takesUnclaimedItem(helper, RIVAL);
    }

    @GameTest(template = "empty", batch = VANILLA)
    public static void vanillaHopperTakesTheItem(GameTestHelper helper) {
        takesUnclaimedItem(helper, HOPPER);
    }

    @GameTest(template = "empty", batch = VANILLA)
    public static void vanillaItemMerges(GameTestHelper helper) {
        takesUnclaimedItem(helper, BIGGER_STACK);
    }

    private static void cannotTakeClaimedItem(GameTestHelper helper, Consumer<ClaimScene> thief) {
        ClaimScene scene = new ClaimScene(helper, WEST_OF_ITEM);

        scene
                .afterAFewTicks(() -> {
                    scene.expectFirstAnswer(scene.alice, GRANTED);

                    thief.accept(scene);

                    boolean untouched = scene.item.isAlive() && scene.item.getItem().getCount() == COUNT;
                    helper.assertTrue(untouched, "A claimed item was taken or changed");
                })
                .thenWaitUntil(() -> scene.expectAnswers(scene.alice, GRANTED, COMMITTED))
                .thenExecute(() -> {
                    helper.assertTrue(scene.item.isRemoved(), "The item is still in the world");
                    GameTestExtras.assertValueEqual(scene.alice.count(DIRT), COUNT, "items the claimant got");
                    GameTestExtras.assertValueEqual(scene.bob.count(DIRT), 0, "items the rival got");
                })
                .thenExecute(scene::end)
                .thenSucceed();
    }

    /** Proves that the thieves above really do steal. */
    private static void takesUnclaimedItem(GameTestHelper helper, Consumer<ClaimScene> thief) {
        ClaimScene scene = new ClaimScene(helper, WEST_OF_ITEM);

        scene
                .afterAFewTicks(() -> {
                    scene.alice.sendClaim(scene.item);
                    scene.alice.awaitNetwork();

                    thief.accept(scene);

                    helper.assertTrue(scene.item.isRemoved(), "The thief did not take the item");
                })
                .thenExecute(scene::end)
                .thenSucceed();
    }

    // Granted, but impossible to hand over

    @GameTest(template = "empty", batch = "claims")
    public static void destroyedItemIsRevoked(GameTestHelper helper) {
        ClaimScene scene = new ClaimScene(helper, WEST_OF_ITEM);

        scene
                .afterAFewTicks(() -> {
                    scene.expectFirstAnswer(scene.alice, GRANTED);

                    scene.item.hurt(helper.getLevel().damageSources().lava(), 100);

                    helper.assertTrue(scene.item.isRemoved(), "The lava did not destroy the item");
                })
                .thenWaitUntil(() -> scene.expectAnswers(scene.alice, GRANTED, REVOKED))
                .thenIdle(A_FEW_TICKS)
                .thenExecute(() -> {
                    scene.expectAnswers(scene.alice, GRANTED, REVOKED);
                    scene.expectTotal(0);
                })
                .thenExecute(scene::end)
                .thenSucceed();
    }

    @GameTest(template = "empty", batch = "claims")
    public static void fullInventoryIsRevoked(GameTestHelper helper) {
        revokedThenFreeForOthers(helper, scene -> ClaimScene.fillInventory(scene.alice));
    }

    @GameTest(template = "empty", batch = "claims")
    public static void teleportedClaimantIsRevoked(GameTestHelper helper) {
        revokedThenFreeForOthers(helper, scene -> scene.alice.teleport(helper.absoluteVec(CORNER)));
    }

    @GameTest(template = "empty", batch = "claims")
    public static void deadClaimantIsRevoked(GameTestHelper helper) {
        revokedThenFreeForOthers(helper, scene -> scene.alice.player.kill());
    }

    @GameTest(template = "empty", batch = "claims")
    public static void claimantInAnotherDimensionIsRevoked(GameTestHelper helper) {
        revokedThenFreeForOthers(helper, scene -> {
            Vec3 position = scene.alice.player.position();
            ServerLevel nether = helper.getLevel().getServer().getLevel(Level.NETHER);

            scene.alice.player.teleportTo(nether, position.x, position.y, position.z, 0.0F, 0.0F);
        });
    }

    @GameTest(template = "empty", batch = "claims")
    public static void pickupRefusedByAnotherModIsRevoked(GameTestHelper helper) {
        ClaimScene scene = new ClaimScene(helper, WEST_OF_ITEM);

        Consumer<EntityItemPickupEvent> otherMod = event -> {
            if (event.getEntity() == scene.alice.player) {
                event.setCanceled(true);
            }
        };
        MinecraftForge.EVENT_BUS.addListener(otherMod);

        revokedThenFreeForOthers(scene, () -> {})
                .thenExecute(() -> MinecraftForge.EVENT_BUS.unregister(otherMod))
                .thenSucceed();
    }

    /** The published copy of the world still shows the player next to the item, but the player has already left. */
    @GameTest(template = "empty", batch = "claims")
    public static void claimantWhoWalkedAwayIsRevoked(GameTestHelper helper) {
        ClaimScene scene = new ClaimScene(helper, WEST_OF_ITEM);

        scene
                .afterAFewTicks(() -> {
                    scene.alice.sendMove(helper.absoluteVec(CORNER));

                    scene.expectFirstAnswer(scene.alice, GRANTED);
                })
                .thenWaitUntil(() -> scene.expectAnswers(scene.alice, GRANTED, REVOKED))
                .thenExecute(() -> {
                    double distance = scene.alice.player.position().distanceTo(scene.item.position());
                    helper.assertTrue(distance > 5, "The player did not walk away");
                    scene.expectNobodyHasIt();

                    scene.expectFirstAnswer(scene.bob, GRANTED);
                })
                .thenWaitUntil(() -> scene.expectAnswers(scene.bob, GRANTED, COMMITTED))
                .thenExecute(() -> scene.expectOnlyOwner(scene.bob))
                .thenExecute(scene::end)
                .thenSucceed();
    }

    @GameTest(template = "empty", batch = "claims")
    public static void disconnectedClaimantLeavesTheItem(GameTestHelper helper) {
        ClaimScene scene = new ClaimScene(helper, WEST_OF_ITEM);

        scene
                .afterAFewTicks(() -> {
                    scene.expectFirstAnswer(scene.alice, GRANTED);

                    scene.alice.leave();
                })
                .thenIdle(A_FEW_TICKS)
                .thenExecute(() -> {
                    scene.expectNobodyHasIt();

                    scene.expectFirstAnswer(scene.bob, GRANTED);
                })
                .thenWaitUntil(() -> scene.expectAnswers(scene.bob, GRANTED, COMMITTED))
                .thenExecute(() -> scene.expectOnlyOwner(scene.bob))
                .thenExecute(scene::end)
                .thenSucceed();
    }

    /**
     * Vanilla takes what fits. The rest must stay in the world, and must not stay reserved. Either final status will do.
     * Vanilla neither fires the Post event nor sends the inventory in this case, so the mod has to send it.
     */
    @GameTest(template = "empty", batch = "claims")
    public static void nearlyFullInventoryLosesNothing(GameTestHelper helper) {
        ClaimScene scene = new ClaimScene(helper, WEST_OF_ITEM);

        scene
                .afterAFewTicks(() -> {
                    ClaimScene.fillInventory(scene.alice);
                    scene.alice.player.getInventory().setItem(7, new ItemStack(DIRT, 62));

                    scene.expectFirstAnswer(scene.alice, GRANTED);
                })
                .thenWaitUntil(scene.alice::finalAnswer)
                .thenExecute(() -> {
                    GameTestExtras.assertValueEqual(scene.alice.count(DIRT), 64, "items the claimant has");

                    int known = scene.alice.countKnownAtLastAnswer(DIRT);
                    GameTestExtras.assertValueEqual(known, 64, "items the client knew of when the claim ended");
                    GameTestExtras.assertValueEqual(scene.inWorld(), COUNT - 2, "items left in the world");

                    scene.expectFirstAnswer(scene.bob, GRANTED);
                })
                .thenWaitUntil(() -> scene.expectAnswers(scene.bob, GRANTED, COMMITTED))
                .thenExecute(() -> {
                    GameTestExtras.assertValueEqual(scene.bob.count(DIRT), COUNT - 2, "items the second player got");
                    scene.expectTotal(62 + COUNT);
                })
                .thenExecute(scene::end)
                .thenSucceed();
    }

    private static void revokedThenFreeForOthers(GameTestHelper helper, Consumer<ClaimScene> mishap) {
        ClaimScene scene = new ClaimScene(helper, WEST_OF_ITEM);
        revokedThenFreeForOthers(scene, () -> mishap.accept(scene)).thenSucceed();
    }

    /** Alice is granted the item, then something goes wrong before the server can hand it over. */
    private static GameTestSequence revokedThenFreeForOthers(ClaimScene scene, Runnable mishap) {
        return scene
                .afterAFewTicks(() -> {
                    scene.expectFirstAnswer(scene.alice, GRANTED);

                    mishap.run();
                })
                .thenWaitUntil(() -> scene.expectAnswers(scene.alice, GRANTED, REVOKED))
                .thenExecute(() -> {
                    scene.expectNobodyHasIt();

                    scene.expectFirstAnswer(scene.bob, GRANTED);
                })
                .thenWaitUntil(() -> scene.expectAnswers(scene.bob, GRANTED, COMMITTED))
                .thenExecute(() -> {
                    scene.expectOnlyOwner(scene.bob);
                    scene.expectAnswers(scene.alice, GRANTED, REVOKED);
                })
                .thenExecute(scene::end);
    }

    // Refused at once

    /** Has its own batch, because a test that blocks the server would use up this item's pickup delay. */
    @GameTest(template = "empty", batch = "claims_timing")
    public static void pickupDelayIsMeasuredInRealTime(GameTestHelper helper) {
        ClaimScene scene = new ClaimScene(helper, WEST_OF_ITEM);
        scene.item.setDefaultPickUpDelay();

        // The whole delay passes in three slow ticks, so vanilla's own countdown has hardly moved.
        int[] thirdOfDelayMillis = new int[1];
        Runnable slowTick = () -> sleep(thirdOfDelayMillis[0]);

        scene
                .afterAFewTicks(() -> {
                    ClaimResultPayload answer = scene.expectFirstAnswer(scene.alice, TOO_EARLY);

                    int retryAfterMillis = answer.retryAfterMillis();
                    helper.assertTrue(retryAfterMillis > 250 && retryAfterMillis <= 500,
                            "A 500 ms delay that just began gave a retry after " + retryAfterMillis + " ms");

                    thirdOfDelayMillis[0] = retryAfterMillis / 3 + 1;
                })
                .thenExecuteAfter(1, slowTick)
                .thenExecuteAfter(1, slowTick)
                .thenExecuteAfter(1, slowTick)
                .thenExecute(() -> scene.expectFirstAnswer(scene.alice, GRANTED))
                .thenWaitUntil(() -> scene.expectAnswers(scene.alice, GRANTED, COMMITTED))
                .thenExecute(() -> scene.expectOnlyOwner(scene.alice))
                .thenExecute(scene::end)
                .thenSucceed();
    }

    @GameTest(template = "empty", batch = "claims")
    public static void itemThatCanNeverBePickedUpIsNotGranted(GameTestHelper helper) {
        ClaimScene scene = new ClaimScene(helper, WEST_OF_ITEM);
        scene.item.setNeverPickUp();

        scene
                .afterAFewTicks(() -> {
                    scene.alice.claimDuringThisTick(scene.item);

                    scene.expectNoGrant(scene.alice);
                })
                .thenIdle(A_FEW_TICKS)
                .thenExecute(scene::expectNobodyHasIt)
                .thenExecute(scene::end)
                .thenSucceed();
    }

    @GameTest(template = "empty", batch = "claims")
    public static void itemOutOfReachIsDenied(GameTestHelper helper) {
        // Farther than any allowance for a slow tick.
        Vec3 farAboveItem = ITEM.add(0, 12, 0);
        ClaimScene scene = new ClaimScene(helper, farAboveItem);

        scene
                .afterAFewTicks(() -> scene.expectFirstAnswer(scene.alice, DENIED))
                .thenIdle(A_FEW_TICKS)
                .thenExecute(() -> {
                    scene.expectAnswers(scene.alice, DENIED);
                    scene.expectNobodyHasIt();
                })
                .thenExecute(scene::end)
                .thenSucceed();
    }

    @GameTest(template = "empty", batch = "claims")
    public static void itemReservedForAnotherPlayerIsDenied(GameTestHelper helper) {
        ClaimScene scene = new ClaimScene(helper, WEST_OF_ITEM);
        scene.item.setTarget(scene.bob.player.getUUID());

        scene
                .afterAFewTicks(() -> {
                    scene.expectFirstAnswer(scene.alice, DENIED);
                    scene.expectFirstAnswer(scene.bob, GRANTED);
                })
                .thenWaitUntil(() -> scene.expectAnswers(scene.bob, GRANTED, COMMITTED))
                .thenExecute(() -> {
                    scene.expectAnswers(scene.alice, DENIED);
                    scene.expectOnlyOwner(scene.bob);
                })
                .thenExecute(scene::end)
                .thenSucceed();
    }

    @GameTest(template = "empty", batch = "claims")
    public static void spectatorNeverGetsTheItem(GameTestHelper helper) {
        ClaimScene scene = new ClaimScene(helper, WEST_OF_ITEM);
        scene.alice.player.setGameMode(GameType.SPECTATOR);

        scene
                .afterAFewTicks(() -> scene.alice.claimDuringThisTick(scene.item))
                .thenWaitUntil(() -> {
                    ClaimStatus last = scene.alice.finalAnswer();
                    helper.assertTrue(last == DENIED || last == REVOKED, "A spectator was told " + last);
                })
                .thenExecute(scene::expectNobodyHasIt)
                .thenExecute(scene::end)
                .thenSucceed();
    }

    // Vanilla was faster

    /** The published copy of the world still contains the item. */
    @GameTest(template = "empty", batch = "claims")
    public static void alreadyPickedUpThisTickIsCommitted(GameTestHelper helper) {
        alreadyPickedUp(helper, 0, false);
    }

    /** The published copy of the world no longer contains the item. */
    @GameTest(template = "empty", batch = "claims")
    public static void alreadyPickedUpEarlierIsCommitted(GameTestHelper helper) {
        alreadyPickedUp(helper, A_FEW_TICKS, false);
    }

    /** A rival can still reserve an item that is already gone. That must not turn the owner's answer into DENIED. */
    @GameTest(template = "empty", batch = "claims")
    public static void alreadyPickedUpIsCommittedDespiteARivalsClaim(GameTestHelper helper) {
        alreadyPickedUp(helper, 0, true);
    }

    private static void alreadyPickedUp(GameTestHelper helper, int ticksBeforeClaim, boolean rivalFirst) {
        ClaimScene scene = new ClaimScene(helper, WEST_OF_ITEM);
        MockClient first = rivalFirst ? scene.bob : scene.alice;
        MockClient second = rivalFirst ? scene.alice : scene.bob;

        scene
                .afterAFewTicks(() -> {
                    scene.alice.vanillaTick();

                    scene.expectOnlyOwner(scene.alice);
                })
                .thenIdle(ticksBeforeClaim)
                .thenExecute(() -> {
                    first.sendClaim(scene.item);
                    first.awaitNetwork();

                    second.sendClaim(scene.item);
                    second.awaitNetwork();
                })
                .thenWaitUntil(scene.alice::finalAnswer)
                .thenWaitUntil(scene.bob::finalAnswer)
                .thenExecute(() -> {
                    GameTestExtras.assertValueEqual(scene.alice.finalAnswer(), COMMITTED, "the owner's final answer");
                    helper.assertTrue(!scene.bob.answers().contains(COMMITTED), "The rival was told COMMITTED");
                    scene.expectOnlyOwner(scene.alice);
                })
                .thenExecute(scene::end)
                .thenSucceed();
    }

    @BeforeBatch(batch = VANILLA)
    public static void turnClaimsOff(ServerLevel level) {
        ServerConfig.FAST_ITEM_CLAIMS.set(false);
    }

    @AfterBatch(batch = VANILLA)
    public static void turnClaimsOn(ServerLevel level) {
        ServerConfig.FAST_ITEM_CLAIMS.set(true);
    }

    private static void sleep(int millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
