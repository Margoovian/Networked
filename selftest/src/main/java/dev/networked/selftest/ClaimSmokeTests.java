package dev.networked.selftest;

import com.mojang.authlib.GameProfile;
import dev.networked.common.protocol.ClaimItemPayload;
import dev.networked.common.protocol.ClaimResultPayload;
import dev.networked.common.protocol.ClaimStatus;
import dev.networked.server.ServerConfig;
import dev.networked.server.claims.ItemClaims;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Fox;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.ItemEntityPickupEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.registration.ChannelAttributes;

/** The server side of item claims, called from another thread as the network would. */
@GameTestHolder("networkedselftest")
@PrefixGameTestTemplate(false)
public final class ClaimSmokeTests {
    /** Shortens the delays of items by itself when the server is slow. */
    private static final boolean TT20 = ModList.get().isLoaded("tt20");
    private static final BlockPos FLOOR = new BlockPos(4, 1, 2);

    @GameTest(template = "empty", batch = "claims")
    public static void grantThenCommitWithRivals(GameTestHelper helper) {
        Tester alice = new Tester(helper);
        Tester bob = new Tester(helper);
        ItemEntity item = drop(helper, 3);
        helper.runAfterDelay(2, () -> {
            alice.claim(item);
            bob.claim(item);
            alice.expect(helper, ClaimStatus.GRANTED);
            bob.expect(helper, ClaimStatus.DENIED);
            helper.assertTrue(item.isAlive() && alice.diamonds() == 0, "The network thread must not touch the world");

            item.playerTouch(bob.player);
            HopperBlockEntity.addItem(new SimpleContainer(5), item);
            helper.assertTrue(item.isAlive() && item.getItem().getCount() == 3, "A rival took a claimed item");

            helper.runAfterDelay(4, () -> {
                helper.assertTrue(alice.diamonds() == 3 && item.isRemoved(), "Alice should have the item");
                alice.expect(helper, ClaimStatus.GRANTED, null, ClaimStatus.COMMITTED);
                helper.assertTrue(ItemClaims.table().holder(item.getId()) == null, "Not released");
                bob.claim(item);
                bob.expect(helper, ClaimStatus.DENIED, ClaimStatus.DENIED);
                finish(helper, alice, bob);
            });
        });
    }

    @GameTest(template = "empty", batch = "claims", timeoutTicks = 400)
    public static void foxLeavesReservedItem(GameTestHelper helper) {
        rivalWaitsForRelease(helper, () -> {
            Fox fox = helper.spawn(EntityType.FOX, FLOOR.above());
            fox.setNoAi(true); // Stays put, but still picks things up.
            return fox;
        });
    }

    @GameTest(template = "empty", batch = "claims", timeoutTicks = 400)
    public static void hopperLeavesReservedItem(GameTestHelper helper) {
        rivalWaitsForRelease(helper, () -> helper.spawn(EntityType.HOPPER_MINECART, FLOOR.above()));
    }

    @GameTest(template = "empty", batch = "claims", timeoutTicks = 400)
    public static void neighbourDoesNotMergeWithReservedItem(GameTestHelper helper) {
        rivalWaitsForRelease(helper, () -> drop(helper, 5));
    }

    /** Reserves an item without committing. The rival must leave it alone, and take it once it is released. */
    private static void rivalWaitsForRelease(GameTestHelper helper, Supplier<Entity> spawnRival) {
        Tester alice = new Tester(helper);
        ItemEntity item = drop(helper, 3);
        helper.runAfterDelay(2, () -> {
            UUID holder = alice.player.getUUID();
            ItemClaims.table().claim(holder, item.getId(), System.nanoTime());
            helper.assertTrue(holder.equals(ItemClaims.table().holder(item.getId())), "Not reserved");
            Entity rival = spawnRival.get();
            helper.runAfterDelay(100, () -> {
                helper.assertTrue(item.isAlive() && item.getItem().getCount() == 3, "The rival took the reserved item");
                helper.assertTrue(rival.isAlive(), "The rival merged into the reserved item");
                ItemClaims.table().release(item.getId(), holder);
                helper.succeedWhen(() -> {
                    helper.assertTrue(item.isRemoved(), "The rival should take the item once it is free");
                    rival.discard();
                    alice.leave();
                });
            });
        });
    }

    @GameTest(template = "empty", batch = "claims")
    public static void fullInventoryTakesWhatFits(GameTestHelper helper) {
        Tester alice = new Tester(helper);
        fill(alice, new ItemStack(Items.DIAMOND, 62));
        ItemEntity item = drop(helper, 5);
        helper.runAfterDelay(2, () -> {
            alice.claim(item);
            helper.runAfterDelay(3, () -> {
                helper.assertTrue(alice.diamonds() == 64 && item.isAlive() && item.getItem().getCount() == 3, "Should have split 2 and 3");
                alice.expect(helper, ClaimStatus.GRANTED, null, ClaimStatus.COMMITTED);
                alice.claim(item);
                helper.runAfterDelay(3, () -> {
                    helper.assertTrue(item.getItem().getCount() == 3, "Nothing more fits");
                    alice.expect(helper, ClaimStatus.GRANTED, null, ClaimStatus.COMMITTED, ClaimStatus.GRANTED, ClaimStatus.REVOKED);
                    item.discard();
                    finish(helper, alice);
                });
            });
        });
    }

    /** One very slow tick: the delay is over by the clock, but has barely moved in ticks. */
    // Has its own batch, because other tests freeze the server for longer than this delay.
    @GameTest(template = "empty", batch = "claims_delay")
    public static void delayIsRealTime(GameTestHelper helper) {
        Tester alice = new Tester(helper);
        ItemEntity item = drop(helper, 1);
        helper.runAfterDelay(1, () -> {
            item.setPickUpDelay(10);
            helper.runAfterDelay(1, () -> {
                alice.claim(item);
                alice.expect(helper, ClaimStatus.TOO_EARLY);
                sleep(550);
                helper.assertTrue(item.hasPickUpDelay() || TT20, "Vanilla should still be counting");
                alice.claim(item);
                helper.runAfterDelay(1, () -> {
                    helper.assertTrue(alice.diamonds() == 1, "Alice should have the item");
                    alice.expect(helper, ClaimStatus.TOO_EARLY, ClaimStatus.GRANTED, null, ClaimStatus.COMMITTED);
                    finish(helper, alice);
                });
            });
        });
    }

    @GameTest(template = "empty", batch = "claims")
    public static void newDelayStopsAQueuedCommit(GameTestHelper helper) {
        Tester alice = new Tester(helper);
        ItemEntity item = drop(helper, 1);
        helper.runAfterDelay(2, () -> {
            alice.claim(item);
            item.setNeverPickUp();
            helper.runAfterDelay(3, () -> {
                alice.expect(helper, ClaimStatus.GRANTED, ClaimStatus.REVOKED);
                alice.claim(item);
                // TT20 also counts "never" up and down, which can make it "in 27 minutes".
                alice.read();
                boolean inMinutes = TT20 && alice.seen.getLast() == ClaimStatus.TOO_EARLY;
                alice.expect(helper, ClaimStatus.GRANTED, ClaimStatus.REVOKED, inMinutes ? ClaimStatus.TOO_EARLY : ClaimStatus.DENIED);
                item.discard();
                finish(helper, alice);
            });
        });
    }

    @GameTest(template = "empty", batch = "claims")
    public static void crashInAnotherModReleasesTheItem(GameTestHelper helper) {
        Tester alice = new Tester(helper);
        ItemEntity item = drop(helper, 1);
        Consumer<ItemEntityPickupEvent.Pre> broken = event -> {
            if (event.getItemEntity() == item) {
                throw new IllegalStateException("Thrown on purpose by ClaimSmokeTests");
            }
        };
        helper.runAfterDelay(2, () -> {
            NeoForge.EVENT_BUS.addListener(ItemEntityPickupEvent.Pre.class, broken);
            alice.claim(item);
            helper.runAfterDelay(3, () -> {
                NeoForge.EVENT_BUS.unregister(broken);
                helper.assertTrue(ItemClaims.table().holder(item.getId()) == null, "Not released");
                alice.expect(helper, ClaimStatus.GRANTED, ClaimStatus.REVOKED);
                try { Thread.sleep(450); } catch (InterruptedException e) { throw new IllegalStateException(e); }
                alice.claim(item);
                helper.runAfterDelay(3, () -> {
                    helper.assertTrue(alice.diamonds() == 1, "Should work again");
                    finish(helper, alice);
                });
            });
        });
    }

    @GameTest(template = "empty", batch = "claims")
    public static void vanillaPickupFirstCountsAsCommitted(GameTestHelper helper) {
        Tester alice = new Tester(helper);
        Tester bob = new Tester(helper);
        ItemEntity before = drop(helper, 1);
        ItemEntity between = drop(helper, 1);
        before.setPos(before.position().add(0.6, 0, 0));
        helper.runAfterDelay(2, () -> {
            before.playerTouch(alice.player);
            alice.claim(before);
            bob.claim(before);
            bob.expect(helper, ClaimStatus.DENIED);
            alice.claim(between);
            between.playerTouch(alice.player);
            helper.runAfterDelay(3, () -> {
                helper.assertTrue(alice.diamonds() == 2, "Alice should have both");
                alice.expect(helper, null, ClaimStatus.GRANTED, null, ClaimStatus.COMMITTED, ClaimStatus.COMMITTED);
                finish(helper, alice, bob);
            });
        });
    }

    @GameTest(template = "empty", batch = "claims")
    public static void leavingOrMovingAwayReleasesTheItem(GameTestHelper helper) {
        Tester alice = new Tester(helper);
        Tester bob = new Tester(helper);
        ItemEntity first = drop(helper, 1);
        ItemEntity second = drop(helper, 1);
        first.setPos(first.position().add(0.6, 0, 0));
        helper.runAfterDelay(2, () -> {
            alice.claim(first);
            alice.leave();
            bob.claim(second);
            bob.player.setPos(bob.player.position().add(5, 0, 0));
            helper.runAfterDelay(3, () -> {
                helper.assertTrue(first.isAlive() && second.isAlive(), "Nobody should have got anything");
                helper.assertTrue(alice.diamonds() + bob.diamonds() == 0, "Duplicated");
                helper.assertTrue(ItemClaims.table().holder(first.getId()) == null, "First not released");
                helper.assertTrue(ItemClaims.table().holder(second.getId()) == null, "Second not released");
                bob.expect(helper, ClaimStatus.GRANTED, ClaimStatus.REVOKED);
                first.discard();
                second.discard();
                finish(helper, bob);
            });
        });
    }

    @GameTest(template = "empty", batch = "claims")
    public static void floodIsCutOff(GameTestHelper helper) {
        Tester alice = new Tester(helper);
        ItemEntity item = drop(helper, 1);
        helper.runAfterDelay(2, () -> {
            CompletableFuture.runAsync(() -> IntStream.range(0, 20_000).forEach(
                    i -> ItemClaims.onClaimItem(alice.player, new ClaimItemPayload(i, item.getId())))).join();
            helper.runAfterDelay(3, () -> {
                alice.read();
                helper.assertTrue(alice.diamonds() == 1, "The first claim should have worked");
                helper.assertTrue(alice.seen.size() < 400, "Got " + alice.seen.size() + " answers");
                finish(helper, alice);
            });
        });
    }

    @GameTest(template = "empty", batch = "claimsoff")
    public static void switchedOffMeansVanilla(GameTestHelper helper) {
        ServerConfig.FAST_ITEM_CLAIMS.set(false);
        Tester alice = new Tester(helper);
        ItemEntity item = drop(helper, 1);
        helper.runAfterDelay(2, () -> {
            try {
                alice.claim(item);
                alice.expect(helper, ClaimStatus.DISABLED);
                item.playerTouch(alice.player);
                helper.assertTrue(alice.diamonds() == 1, "Vanilla pickup should work");
            } finally {
                ServerConfig.FAST_ITEM_CLAIMS.set(true);
            }
            finish(helper, alice);
        });
    }

    private static ItemEntity drop(GameTestHelper helper, int count) {
        helper.setBlock(FLOOR, Blocks.STONE);
        BlockPos pos = helper.absolutePos(FLOOR.above());
        ItemEntity item = new ItemEntity(helper.getLevel(), pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, new ItemStack(Items.DIAMOND, count), 0, 0, 0);
        helper.getLevel().addFreshEntity(item);
        return item;
    }

    private static void fill(Tester tester, ItemStack first) {
        tester.player.getInventory().setItem(0, first);
        for (int slot = 1; slot < 36; slot++) {
            tester.player.getInventory().setItem(slot, new ItemStack(Items.DIRT, 64));
        }
        tester.player.inventoryMenu.broadcastChanges();
        tester.channel.outboundMessages().clear();
    }

    private static void finish(GameTestHelper helper, Tester... testers) {
        for (Tester tester : testers) {
            tester.leave();
        }
        helper.succeed();
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    private static final class Tester {
        final ServerPlayer player;
        final EmbeddedChannel channel;
        /** Statuses in the order they were sent. Null is an inventory update. */
        final List<ClaimStatus> seen = new ArrayList<>();
        private int nextClaim;

        Tester(GameTestHelper helper) {
            helper.setBlock(FLOOR, Blocks.STONE);
            CommonListenerCookie cookie = CommonListenerCookie.createInitial(new GameProfile(UUID.randomUUID(), "net-claimer"), false);
            this.player = new ServerPlayer(helper.getLevel().getServer(), helper.getLevel(), cookie.gameProfile(), cookie.clientInformation());
            Connection connection = new Connection(PacketFlow.SERVERBOUND);
            this.channel = new EmbeddedChannel(connection);
            MockClient.negotiate(connection);
            helper.getLevel().getServer().getPlayerList().placeNewPlayer(connection, this.player, cookie);
            ChannelAttributes.getOrCreateAdHocChannels(connection).add(ClaimResultPayload.TYPE.id());
            this.player.setGameMode(GameType.SURVIVAL);
            BlockPos feet = helper.absolutePos(FLOOR.above());
            this.player.moveTo(feet.getX() + 0.5, feet.getY(), feet.getZ() + 0.5);
            this.channel.outboundMessages().clear();
        }

        void claim(ItemEntity item) {
            ClaimItemPayload claim = new ClaimItemPayload(this.nextClaim++, item.getId());
            CompletableFuture.runAsync(() -> ItemClaims.onClaimItem(this.player, claim)).join();
        }

        int diamonds() {
            return this.player.getInventory().countItem(Items.DIAMOND);
        }

        void read() {
            for (Object message; (message = this.channel.readOutbound()) != null; ) {
                if (message instanceof ClientboundCustomPayloadPacket packet && packet.payload() instanceof ClaimResultPayload result) {
                    this.seen.add(result.status());
                } else if (message instanceof ClientboundContainerSetSlotPacket) {
                    this.seen.add(null);
                }
            }
        }

        void expect(GameTestHelper helper, ClaimStatus... expected) {
            this.read();
            helper.assertTrue(this.seen.equals(Arrays.asList(expected)), "Expected " + Arrays.toString(expected) + " but got " + this.seen);
        }

        void leave() {
            this.player.server.getPlayerList().remove(this.player);
        }
    }
}
