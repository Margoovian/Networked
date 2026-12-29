package dev.networked.selftest;

import dev.networked.common.protocol.ClaimStatus;
import dev.networked.server.clock.Timestamped;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket.Action;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.LecternMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.fml.util.ObfuscationReflectionHelper;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

/** Bugs found in review. Each of these failed before it was fixed. */
@GameTestHolder("networkedselftest")
@PrefixGameTestTemplate(false)
public final class RegressionTests {
    private static final long NANOS_PER_MILLI = 1_000_000L;

    /** Digs that began this long before now can all be over already. */
    private static final long LONG_AGO_NANOS = 10_000 * NANOS_PER_MILLI;

    private static final int FLOOD_PACKETS = 100_000;

    private static final BlockPos FIRST = new BlockPos(3, 2, 4);
    private static final BlockPos SECOND = new BlockPos(5, 2, 4);

    /** {@code ItemEntity.pickupDelay}, by its name in the released game. */
    private static final String PICKUP_DELAY = "f_31986_";

    private static MockClient joinMiner(GameTestHelper helper) {
        BlockPos.betweenClosed(0, 1, 0, 8, 1, 8).forEach(position -> helper.setBlock(position, Blocks.STONE));

        MockClient miner = new MockClient(helper.getLevel(), "miner", helper.absoluteVec(new Vec3(4.5, 2, 2.5)));
        miner.player.setOnGround(true);
        return miner;
    }

    private static void act(GameTestHelper helper, ServerPlayer player, Action action, BlockPos position, long arrival) {
        var packet = new ServerboundPlayerActionPacket(action, helper.absolutePos(position), Direction.UP, 1);
        ((Timestamped) packet).networked$markArrival(arrival);
        player.connection.handlePlayerAction(packet);
    }

    private static int countDropped(GameTestHelper helper, Item item) {
        AABB testArea = GameTestExtras.testArea(helper).inflate(2);
        return helper.getLevel().getEntitiesOfClass(ItemEntity.class, testArea, entity -> entity.getItem().is(item)).size();
    }

    /** An honest player who mines ore slightly early and then selects a sword still gets the drop. */
    @GameTest(template = "empty", batch = "regression")
    public static void oreDropSurvivesToolSwitch(GameTestHelper helper) {
        MockClient miner = joinMiner(helper);
        helper.setBlock(FIRST, Blocks.DIAMOND_ORE);
        miner.player.getInventory().setItem(0, new ItemStack(Items.IRON_PICKAXE));
        miner.player.getInventory().setItem(1, new ItemStack(Items.IRON_SWORD));
        long start = System.nanoTime() - LONG_AGO_NANOS;

        // The ore needs 15 ticks, and the server has seen 8.
        act(helper, miner.player, Action.START_DESTROY_BLOCK, FIRST, start);
        act(helper, miner.player, Action.STOP_DESTROY_BLOCK, FIRST, start + 400 * NANOS_PER_MILLI);
        helper.assertBlockPresent(Blocks.DIAMOND_ORE, FIRST);

        miner.player.getInventory().selected = 1;
        miner.player.gameMode.tick();

        helper.assertBlockPresent(Blocks.AIR, FIRST);
        int drops = countDropped(helper, Items.DIAMOND);
        miner.leave();
        helper.assertTrue(drops == 1, "The ore broke and dropped " + drops + " diamonds");
        helper.succeed();
    }

    /** A tool cannot lend its speed without wearing out. */
    @GameTest(template = "empty", batch = "regression")
    public static void toolSpeedNeedsTheTool(GameTestHelper helper) {
        MockClient miner = joinMiner(helper);
        helper.setBlock(FIRST, Blocks.DIRT);
        // 8 ticks for dirt instead of 15.
        ItemStack shovel = new ItemStack(Items.WOODEN_SHOVEL);
        miner.player.getInventory().setItem(0, shovel);
        long start = System.nanoTime() - LONG_AGO_NANOS;

        act(helper, miner.player, Action.START_DESTROY_BLOCK, FIRST, start);
        act(helper, miner.player, Action.STOP_DESTROY_BLOCK, FIRST, start);

        // An empty slot.
        miner.player.getInventory().selected = 1;
        act(helper, miner.player, Action.ABORT_DESTROY_BLOCK, SECOND, start + 400 * NANOS_PER_MILLI);

        boolean broken = helper.getBlockState(FIRST).isAir();
        int damage = shovel.getDamageValue();
        miner.leave();
        helper.assertTrue(!broken || damage > 0,
                "Dirt broke at shovel speed (400 ms, bare hand needs 700), shovel damage " + damage);
        helper.succeed();
    }

    /** A tool that breaks on one block must not have mined the next one. */
    @GameTest(template = "empty", batch = "regression")
    public static void brokenToolDoesNotMineTheNextBlock(GameTestHelper helper) {
        MockClient miner = joinMiner(helper);
        helper.setBlock(FIRST, Blocks.STONE);
        helper.setBlock(SECOND, Blocks.STONE);

        // 23 ticks for stone instead of 150, and just enough left for one block.
        ItemStack pickaxe = new ItemStack(Items.WOODEN_PICKAXE);
        pickaxe.setDamageValue(pickaxe.getMaxDamage() - 1);
        miner.player.getInventory().setItem(0, pickaxe);
        long start = System.nanoTime() - LONG_AGO_NANOS;

        act(helper, miner.player, Action.START_DESTROY_BLOCK, FIRST, start);
        act(helper, miner.player, Action.STOP_DESTROY_BLOCK, FIRST, start + 400 * NANOS_PER_MILLI);
        act(helper, miner.player, Action.START_DESTROY_BLOCK, SECOND, start + 400 * NANOS_PER_MILLI);
        act(helper, miner.player, Action.STOP_DESTROY_BLOCK, SECOND, start + 800 * NANOS_PER_MILLI);
        miner.player.gameMode.tick();

        boolean firstBroken = helper.getBlockState(FIRST).isAir();
        boolean secondBroken = helper.getBlockState(SECOND).isAir();
        miner.leave();

        helper.assertTrue(firstBroken && pickaxe.isEmpty(), "The pickaxe should have broken on the first block");
        helper.assertTrue(!secondBroken, "The second block broke at the speed of a pickaxe that no longer exists");
        helper.succeed();
    }

    /** Blocks with no hardness must count towards the queue's limit too. */
    @GameTest(template = "empty", batch = "regression")
    public static void digQueueCannotBeFlooded(GameTestHelper helper) {
        MockClient miner = joinMiner(helper);
        helper.setBlock(FIRST, Blocks.DIRT);
        helper.setBlock(SECOND, Blocks.VINE);
        long now = System.nanoTime();

        act(helper, miner.player, Action.START_DESTROY_BLOCK, FIRST, now);
        act(helper, miner.player, Action.STOP_DESTROY_BLOCK, FIRST, now);
        act(helper, miner.player, Action.START_DESTROY_BLOCK, SECOND, now);
        // What placing a torch into the vine does.
        helper.setBlock(SECOND, Blocks.TORCH);

        long floodStart = System.nanoTime();

        for (int i = 0; i < FLOOD_PACKETS; i++) {
            act(helper, miner.player, Action.STOP_DESTROY_BLOCK, SECOND, now);
        }

        long millis = (System.nanoTime() - floodStart) / NANOS_PER_MILLI;
        miner.leave();

        // 41 s before the fix, and well under a second since.
        helper.assertTrue(millis < 5_000, FLOOD_PACKETS + " packets kept the server busy for " + millis + " ms");
        helper.succeed();
    }

    /** What a vanilla client's main inventory shows after picking something up with a lectern open. */
    @GameTest(template = "empty", batch = "regression")
    public static void pickupWithLecternOpenReachesTheClient(GameTestHelper helper) {
        ClaimScene scene = new ClaimScene(helper, ClaimScene.WEST_OF_ITEM);
        ServerPlayer player = scene.alice.player;

        scene
                .afterAFewTicks(() -> {
                    fillHotbar(player);
                    openLectern(player);
                    helper.assertTrue(player.containerMenu instanceof LecternMenu, "No lectern");

                    scene.alice.received.clear();
                    scene.expectFirstAnswer(scene.alice, ClaimStatus.GRANTED);
                })
                .thenWaitUntil(() -> scene.expectAnswers(scene.alice, ClaimStatus.GRANTED, ClaimStatus.COMMITTED))
                .thenExecute(() -> {
                    scene.expectOnlyOwner(scene.alice);
                    assertClientLearnsOfItsDirt(helper, scene.alice);
                })
                .thenExecute(scene::end)
                .thenSucceed();
    }

    private static void fillHotbar(ServerPlayer player) {
        for (int slot = 0; slot < 9; slot++) {
            player.getInventory().setItem(slot, new ItemStack(Items.COBBLESTONE, 64));
        }

        player.inventoryMenu.broadcastChanges();
    }

    private static void openLectern(ServerPlayer player) {
        player.openMenu(new SimpleMenuProvider((id, inventory, viewer) -> new LecternMenu(id), Component.literal("x")));
    }

    /** Either while the lectern is still open, or when it is closed. */
    private static void assertClientLearnsOfItsDirt(GameTestHelper helper, MockClient client) {
        List<String> seen = new ArrayList<>();
        boolean visible = false;

        for (ClientboundContainerSetSlotPacket update : slotUpdates(client)) {
            seen.add("open:" + describe(update));

            // ClientPacketListener.handleContainerSetSlot ignores menu 0's main slots while another menu is open.
            if (update.getContainerId() == ClientboundContainerSetSlotPacket.PLAYER_INVENTORY) {
                visible = true;
            }
        }

        client.received.clear();
        client.player.doCloseContainer();
        client.vanillaTick();
        client.player.tick();

        for (ClientboundContainerSetSlotPacket update : slotUpdates(client)) {
            seen.add("closed:" + describe(update));

            if (update.getItem().is(ClaimScene.DIRT)) {
                visible = true;
            }
        }

        helper.assertTrue(visible, "The client never learns of its dirt: " + seen);
    }

    private static List<ClientboundContainerSetSlotPacket> slotUpdates(MockClient client) {
        return client.received.stream()
                .filter(ClientboundContainerSetSlotPacket.class::isInstance)
                .map(ClientboundContainerSetSlotPacket.class::cast)
                .toList();
    }

    private static String describe(ClientboundContainerSetSlotPacket update) {
        return update.getContainerId() + "/" + update.getSlot() + "=" + update.getItem();
    }

    /** A full inventory can never receive the item, so it must not keep it from everyone else. */
    @GameTest(template = "empty", batch = "regression")
    public static void fullInventoryCannotLockAnItem(GameTestHelper helper) {
        ClaimScene scene = new ClaimScene(helper, ClaimScene.WEST_OF_ITEM);
        ClaimScene.fillInventory(scene.alice);
        int[] blocked = new int[1];

        var sequence = helper.startSequence().thenIdle(3);

        for (int i = 0; i < 40; i++) {
            sequence.thenExecuteAfter(1, () -> {
                if (scene.item.isRemoved()) {
                    return;
                }

                scene.alice.sendClaim(scene.item);
                scene.alice.awaitNetwork();
                scene.bob.vanillaTick();

                if (!scene.item.isRemoved()) {
                    blocked[0]++;
                }
            });
        }

        sequence
                .thenExecute(() -> {
                    scene.end();
                    helper.assertTrue(blocked[0] <= 5, "Bob stood on the item for 40 ticks and was blocked in " + blocked[0]);
                })
                .thenSucceed();
    }

    /** Another mod writes the field directly, for example through an access transformer. */
    @GameTest(template = "empty", batch = "regression")
    public static void directlyWrittenDelayIsNoticed(GameTestHelper helper) {
        ClaimScene scene = new ClaimScene(helper, ClaimScene.WEST_OF_ITEM);

        ObfuscationReflectionHelper.setPrivateValue(ItemEntity.class, scene.item, 6000, PICKUP_DELAY);

        scene
                .afterAFewTicks(() -> scene.expectFirstAnswer(scene.alice, ClaimStatus.TOO_EARLY))
                .thenExecute(scene::end)
                .thenSucceed();
    }
}
