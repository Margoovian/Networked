package dev.networked.selftest;

import dev.networked.common.protocol.ClaimStatus;
import dev.networked.server.clock.Timestamped;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket.Action;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.LecternMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Bugs found in review. Each of these failed before it was fixed. */
@GameTestHolder("networkedselftest")
@PrefixGameTestTemplate(false)
public final class RegressionTests {
    private static final long MS = 1_000_000L;
    private static final BlockPos A = new BlockPos(3, 2, 4);
    private static final BlockPos B = new BlockPos(5, 2, 4);

    private static MockClient miner(GameTestHelper h) {
        BlockPos.betweenClosed(0, 1, 0, 8, 1, 8).forEach(pos -> h.setBlock(pos, Blocks.STONE));
        MockClient c = new MockClient(h.getLevel(), "miner", h.absoluteVec(new Vec3(4.5, 2, 2.5)));
        c.player.setOnGround(true);
        return c;
    }

    private static void act(GameTestHelper h, ServerPlayer p, Action action, BlockPos pos, long at) {
        var packet = new ServerboundPlayerActionPacket(action, h.absolutePos(pos), Direction.UP, 1);
        ((Timestamped) packet).networked$markArrival(at);
        p.connection.handlePlayerAction(packet);
    }

    private static int dropped(GameTestHelper h, net.minecraft.world.item.Item item) {
        return h.getLevel().getEntitiesOfClass(ItemEntity.class, h.getBounds().inflate(2), e -> e.getItem().is(item)).size();
    }

    /** An honest player who mines ore slightly early and then selects a sword still gets the drop. */
    @GameTest(template = "empty", batch = "regression")
    public static void oreDropSurvivesToolSwitch(GameTestHelper h) {
        MockClient c = miner(h);
        h.setBlock(A, Blocks.DIAMOND_ORE);
        c.player.getInventory().setItem(0, new ItemStack(Items.IRON_PICKAXE));
        c.player.getInventory().setItem(1, new ItemStack(Items.IRON_SWORD));
        long start = System.nanoTime() - 10_000 * MS;
        act(h, c.player, Action.START_DESTROY_BLOCK, A, start);
        act(h, c.player, Action.STOP_DESTROY_BLOCK, A, start + 400 * MS); // 15 ticks needed, 8 seen
        h.assertBlockPresent(Blocks.DIAMOND_ORE, A);
        c.player.getInventory().selected = 1;
        c.player.gameMode.tick();
        h.assertBlockPresent(Blocks.AIR, A);
        int drops = dropped(h, Items.DIAMOND);
        c.leave();
        h.assertTrue(drops == 1, "The ore broke and dropped " + drops + " diamonds");
        h.succeed();
    }

    /** A tool cannot lend its speed without wearing out. */
    @GameTest(template = "empty", batch = "regression")
    public static void toolSpeedNeedsTheTool(GameTestHelper h) {
        MockClient c = miner(h);
        h.setBlock(A, Blocks.DIRT);
        ItemStack shovel = new ItemStack(Items.WOODEN_SHOVEL); // 8 ticks instead of 15
        c.player.getInventory().setItem(0, shovel);
        long start = System.nanoTime() - 10_000 * MS;
        act(h, c.player, Action.START_DESTROY_BLOCK, A, start);
        act(h, c.player, Action.STOP_DESTROY_BLOCK, A, start);
        c.player.getInventory().selected = 1; // empty
        act(h, c.player, Action.ABORT_DESTROY_BLOCK, B, start + 400 * MS);
        boolean broken = h.getBlockState(A).isAir();
        int damage = shovel.getDamageValue();
        c.leave();
        h.assertTrue(!broken || damage > 0, "Dirt broke at shovel speed (400 ms, bare hand needs 700), shovel damage " + damage);
        h.succeed();
    }

    /** Blocks with no hardness must count towards the queue's limit too. */
    @GameTest(template = "empty", batch = "regression")
    public static void digQueueCannotBeFlooded(GameTestHelper h) {
        MockClient c = miner(h);
        h.setBlock(A, Blocks.DIRT);
        h.setBlock(B, Blocks.VINE);
        long now = System.nanoTime();
        act(h, c.player, Action.START_DESTROY_BLOCK, A, now);
        act(h, c.player, Action.STOP_DESTROY_BLOCK, A, now);
        act(h, c.player, Action.START_DESTROY_BLOCK, B, now);
        h.setBlock(B, Blocks.TORCH); // what placing a torch into the vine does
        long begin = System.nanoTime();
        for (int i = 0; i < 100_000; i++) {
            act(h, c.player, Action.STOP_DESTROY_BLOCK, B, now);
        }
        long millis = (System.nanoTime() - begin) / MS;
        c.leave();
        // 41 s before the fix, and well under a second since.
        h.assertTrue(millis < 5_000, "100000 packets kept the server busy for " + millis + " ms");
        h.succeed();
    }

    /** What a vanilla client's main inventory shows after picking something up with a lectern open. */
    @GameTest(template = "empty", batch = "regression")
    public static void pickupWithLecternOpenReachesTheClient(GameTestHelper h) {
        ClaimScene scene = new ClaimScene(h, ClaimScene.WEST_OF_ITEM);
        ServerPlayer p = scene.alice.player;
        scene.afterAFewTicks(() -> {
            for (int slot = 0; slot < 9; slot++) {
                p.getInventory().setItem(slot, new ItemStack(Items.COBBLESTONE, 64));
            }
            p.inventoryMenu.broadcastChanges();
            p.openMenu(new SimpleMenuProvider((id, inv, who) -> new LecternMenu(id), net.minecraft.network.chat.Component.literal("x")));
            h.assertTrue(p.containerMenu instanceof LecternMenu, "No lectern");
            scene.alice.received.clear();
            scene.expectFirstAnswer(scene.alice, ClaimStatus.GRANTED);
        }).thenWaitUntil(() -> scene.expectAnswers(scene.alice, ClaimStatus.GRANTED, ClaimStatus.COMMITTED)).thenExecute(() -> {
            scene.expectOnlyOwner(scene.alice);
            List<String> seen = new ArrayList<>();
            boolean visible = false;
            for (Object o : scene.alice.received) {
                if (o instanceof ClientboundContainerSetSlotPacket s) {
                    seen.add("open:" + s.getContainerId() + "/" + s.getSlot() + "=" + s.getItem());
                    // ClientPacketListener.handleContainerSetSlot ignores menu 0's main slots while another menu is open.
                    visible |= s.getContainerId() == -2;
                }
            }
            scene.alice.received.clear();
            p.doCloseContainer();
            scene.alice.vanillaTick();
            p.tick();
            for (Object o : scene.alice.received) {
                if (o instanceof ClientboundContainerSetSlotPacket s) {
                    seen.add("closed:" + s.getContainerId() + "/" + s.getSlot() + "=" + s.getItem());
                    visible |= s.getItem().is(ClaimScene.DIRT);
                }
            }
            h.assertTrue(visible, "The client never learns of its dirt: " + seen);
        }).thenExecute(scene::end).thenSucceed();
    }

    /** A full inventory can never receive the item, so it must not keep it from everyone else. */
    @GameTest(template = "empty", batch = "regression")
    public static void fullInventoryCannotLockAnItem(GameTestHelper h) {
        ClaimScene scene = new ClaimScene(h, ClaimScene.WEST_OF_ITEM);
        ClaimScene.fillInventory(scene.alice);
        int[] blocked = new int[1];
        var sequence = h.startSequence().thenIdle(3);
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
        sequence.thenExecute(() -> {
            scene.end();
            h.assertTrue(blocked[0] <= 5, "Bob stood on the item for 40 ticks and was blocked in " + blocked[0]);
        }).thenSucceed();
    }

    /** Another mod writes the field directly, for example through an access transformer. */
    @GameTest(template = "empty", batch = "regression")
    public static void directlyWrittenDelayIsNoticed(GameTestHelper h) {
        ClaimScene scene = new ClaimScene(h, ClaimScene.WEST_OF_ITEM);
        net.neoforged.fml.util.ObfuscationReflectionHelper.setPrivateValue(ItemEntity.class, scene.item, 6000, "pickupDelay");
        scene.afterAFewTicks(() -> scene.expectFirstAnswer(scene.alice, ClaimStatus.TOO_EARLY)).thenExecute(scene::end).thenSucceed();
    }
}
