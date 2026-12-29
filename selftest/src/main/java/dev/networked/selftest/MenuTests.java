package dev.networked.selftest;

import dev.networked.common.protocol.ClaimStatus;
import java.util.List;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.network.protocol.game.ServerboundContainerClosePacket;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.inventory.LecternMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** A pickup into the main inventory while a menu without player slots (a lectern) is open. */
@GameTestHolder("networkedselftest")
@PrefixGameTestTemplate(false)
public final class MenuTests {
    @GameTest(template = "empty", batch = "claims")
    public static void claimWithLecternOpenReachesTheScreen(GameTestHelper helper) {
        run(helper, true);
    }

    /** Control: exactly the same with vanilla's pickup. */
    @GameTest(template = "empty", batch = "claims_vanilla")
    public static void vanillaWithLecternOpenReachesTheScreen(GameTestHelper helper) {
        run(helper, false);
    }

    private static void run(GameTestHelper helper, boolean networked) {
        ClaimScene scene = new ClaimScene(helper, ClaimScene.WEST_OF_ITEM);
        MockClient alice = scene.alice;
        for (int slot = 0; slot < 9; slot++) {
            alice.player.getInventory().setItem(slot, new ItemStack(Items.COBBLESTONE, 64)); // Hotbar full, so slot 9 is next.
        }
        int[] opened = new int[2];
        scene.afterAFewTicks(() -> {
            alice.player.openMenu(new SimpleMenuProvider((id, inventory, player) -> new LecternMenu(id), Component.literal("lectern")));
            opened[0] = alice.player.containerMenu.containerId;
            opened[1] = alice.received.size();
            if (networked) {
                scene.expectFirstAnswer(alice, ClaimStatus.GRANTED);
            } else {
                alice.vanillaTick();
            }
        }).thenIdle(ClaimScene.A_FEW_TICKS).thenExecute(() -> {
            int closedAt = alice.received.size();
            alice.player.connection.handleContainerClose(new ServerboundContainerClosePacket(opened[0]));
            opened[0] = closedAt;
        }).thenIdle(20).thenExecute(() -> {
            int known = knownInSlot9(alice.received, opened[1], opened[0]);
            helper.assertValueEqual(alice.player.getInventory().getItem(9).getCount(), ClaimScene.COUNT, "dirt in slot 9 on the server");
            helper.assertValueEqual(known, ClaimScene.COUNT, "dirt in slot 9 on the client's screen");
        }).thenExecute(scene::end).thenSucceed();
    }

    /**
     * The client predicted 5 dirt in slot 0, moved it to slot 9 in a chest screen, asked for a resync and closed the
     * chest, all before the first reply. The claim is denied, so the server has nothing.
     */
    @GameTest(template = "empty", batch = "claims")
    public static void resyncSurvivesClosingTheMenu(GameTestHelper helper) {
        ClaimScene scene = new ClaimScene(helper, ClaimScene.CORNER);
        MockClient alice = scene.alice;
        int[] sent = new int[1];
        scene.afterAFewTicks(() -> {
            alice.player.openMenu(new SimpleMenuProvider((id, inventory, player) -> net.minecraft.world.inventory.ChestMenu.threeRows(id, inventory), Component.literal("chest")));
            var menu = alice.player.containerMenu;
            int from = menu.findSlot(alice.player.getInventory(), 0).getAsInt();
            int to = menu.findSlot(alice.player.getInventory(), 9).getAsInt();
            int state = menu.getStateId();
            sent[0] = alice.received.size();
            var connection = alice.player.connection;
            connection.handleContainerClick(click(menu.containerId, state, from, new ItemStack(Items.DIRT, 5), from, ItemStack.EMPTY));
            connection.handleContainerClick(click(menu.containerId, state, to, ItemStack.EMPTY, to, new ItemStack(Items.DIRT, 5)));
            connection.handleContainerClick(click(menu.containerId, -1, -1, ItemStack.EMPTY, 0, null));
            connection.handleContainerClose(new ServerboundContainerClosePacket(menu.containerId));
            connection.handleContainerClick(click(0, -1, -1, ItemStack.EMPTY, 0, null)); // What PickupPredictions does when the menu changes.
        }).thenIdle(20).thenExecute(() -> {
            boolean corrected = alice.received.subList(sent[0], alice.received.size()).stream().anyMatch(packet ->
                    packet instanceof ClientboundContainerSetContentPacket all && all.getContainerId() == 0
                    || packet instanceof ClientboundContainerSetSlotPacket one && one.getContainerId() <= 0 && one.getSlot() == 9);
            helper.assertTrue(corrected, "The ghost in slot 9 is never corrected");
        }).thenExecute(scene::end).thenSucceed();
    }

    private static net.minecraft.network.protocol.game.ServerboundContainerClickPacket click(int menu, int state, int slot, ItemStack carried, int changed, ItemStack now) {
        var slots = new it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<ItemStack>();
        if (now != null) {
            slots.put(changed, now);
        }
        return new net.minecraft.network.protocol.game.ServerboundContainerClickPacket(menu, state, slot, 0, net.minecraft.world.inventory.ClickType.PICKUP, carried, slots);
    }

    /** As in ClientPacketListener.handleContainerSetSlot and handleContainerContent. */
    private static int knownInSlot9(List<Object> packets, int openedAt, int closedAt) {
        int count = 0;
        for (int i = 0; i < packets.size(); i++) {
            boolean lecternOpen = i >= openedAt && i < closedAt;
            if (packets.get(i) instanceof ClientboundContainerSetContentPacket all && all.getContainerId() == 0) {
                count = all.getItems().get(9).getCount();
            } else if (packets.get(i) instanceof ClientboundContainerSetSlotPacket one && one.getSlot() == 9) {
                if (one.getContainerId() == -2 || one.getContainerId() == 0 && (InventoryMenu.isHotbarSlot(9) || !lecternOpen)) {
                    count = one.getItem().getCount();
                }
            }
        }
        return count;
    }
}
