package dev.networked.selftest;

import dev.networked.common.protocol.ClaimStatus;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import java.util.List;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.network.protocol.game.ServerboundContainerClosePacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.inventory.LecternMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

/** A pickup into the main inventory while a menu without player slots (a lectern) is open. */
@GameTestHolder("networkedselftest")
@PrefixGameTestTemplate(false)
public final class MenuTests {
    /** The menu id of the player's own inventory, which is always there. */
    private static final int INVENTORY_MENU = 0;

    @GameTest(template = "empty", batch = "claims")
    public static void claimWithLecternOpenReachesTheScreen(GameTestHelper helper) {
        pickUpWithLecternOpen(helper, true);
    }

    /** Control: exactly the same with vanilla's pickup. */
    @GameTest(template = "empty", batch = "claims_vanilla")
    public static void vanillaWithLecternOpenReachesTheScreen(GameTestHelper helper) {
        pickUpWithLecternOpen(helper, false);
    }

    private static void pickUpWithLecternOpen(GameTestHelper helper, boolean networked) {
        ClaimScene scene = new ClaimScene(helper, ClaimScene.WEST_OF_ITEM);
        MockClient alice = scene.alice;

        // The hotbar is full, so slot 9 is next.
        for (int slot = 0; slot < 9; slot++) {
            alice.player.getInventory().setItem(slot, new ItemStack(Items.COBBLESTONE, 64));
        }

        int[] lecternId = new int[1];
        // How many packets Alice had received when the lectern was opened and closed.
        int[] openedAt = new int[1];
        int[] closedAt = new int[1];

        scene.afterAFewTicks(() -> {
            alice.player.openMenu(new SimpleMenuProvider((id, inventory, player) -> new LecternMenu(id), Component.literal("lectern")));
            lecternId[0] = alice.player.containerMenu.containerId;
            openedAt[0] = alice.received.size();

            if (networked) {
                scene.expectFirstAnswer(alice, ClaimStatus.GRANTED);
            } else {
                alice.vanillaTick();
            }
        }).thenIdle(ClaimScene.A_FEW_TICKS).thenExecute(() -> {
            closedAt[0] = alice.received.size();
            alice.player.connection.handleContainerClose(new ServerboundContainerClosePacket(lecternId[0]));
        }).thenIdle(20).thenExecute(() -> {
            int known = knownInSlot9(alice.received, openedAt[0], closedAt[0]);
            int owned = alice.player.getInventory().getItem(9).getCount();

            GameTestExtras.assertValueEqual(owned, ClaimScene.COUNT, "dirt in slot 9 on the server");
            GameTestExtras.assertValueEqual(known, ClaimScene.COUNT, "dirt in slot 9 on the client's screen");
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
        int[] receivedBefore = new int[1];

        scene.afterAFewTicks(() -> {
            Component title = Component.literal("chest");
            alice.player.openMenu(new SimpleMenuProvider((id, inventory, player) -> ChestMenu.threeRows(id, inventory), title));
            receivedBefore[0] = alice.received.size();

            moveGhostToSlot9AndClose(alice.player);
        }).thenIdle(20).thenExecute(() -> {
            List<Object> replies = alice.received.subList(receivedBefore[0], alice.received.size());
            boolean corrected = replies.stream().anyMatch(MenuTests::correctsSlot9);

            helper.assertTrue(corrected, "The ghost in slot 9 is never corrected");
        }).thenExecute(scene::end).thenSucceed();
    }

    /** Sends what a client sends when it moves 5 dirt that only it believes in, while a chest is open. */
    private static void moveGhostToSlot9AndClose(ServerPlayer player) {
        AbstractContainerMenu menu = player.containerMenu;
        int from = menu.findSlot(player.getInventory(), 0).getAsInt();
        int to = menu.findSlot(player.getInventory(), 9).getAsInt();
        int state = menu.getStateId();
        ItemStack carriedGhost = new ItemStack(Items.DIRT, 5);
        ItemStack placedGhost = new ItemStack(Items.DIRT, 5);

        player.connection.handleContainerClick(click(menu.containerId, state, from, carriedGhost, ItemStack.EMPTY));
        player.connection.handleContainerClick(click(menu.containerId, state, to, ItemStack.EMPTY, placedGhost));
        player.connection.handleContainerClick(resyncRequest(menu.containerId));
        player.connection.handleContainerClose(new ServerboundContainerClosePacket(menu.containerId));
        // What PickupPredictions does when the menu changes.
        player.connection.handleContainerClick(resyncRequest(INVENTORY_MENU));
    }

    /** A click after which the client believes that it carries {@code carried}, and that the slot holds {@code left}. */
    private static ServerboundContainerClickPacket click(int menu, int state, int slot, ItemStack carried, ItemStack left) {
        Int2ObjectOpenHashMap<ItemStack> changedSlots = new Int2ObjectOpenHashMap<>();
        changedSlots.put(slot, left);

        return new ServerboundContainerClickPacket(menu, state, slot, 0, ClickType.PICKUP, carried, changedSlots);
    }

    /** A click on nothing with an impossible state id, which makes the server send the whole menu. */
    private static ServerboundContainerClickPacket resyncRequest(int menu) {
        return new ServerboundContainerClickPacket(menu, -1, -1, 0, ClickType.PICKUP, ItemStack.EMPTY, new Int2ObjectOpenHashMap<>());
    }

    private static boolean correctsSlot9(Object packet) {
        if (packet instanceof ClientboundContainerSetContentPacket content) {
            return content.getContainerId() == INVENTORY_MENU;
        }

        if (packet instanceof ClientboundContainerSetSlotPacket update) {
            // The negative ids stand for the inventory itself and the carried item.
            return update.getContainerId() <= INVENTORY_MENU && update.getSlot() == 9;
        }

        return false;
    }

    /** As in ClientPacketListener.handleContainerSetSlot and handleContainerContent. */
    private static int knownInSlot9(List<Object> packets, int openedAt, int closedAt) {
        int count = 0;

        for (int i = 0; i < packets.size(); i++) {
            Object packet = packets.get(i);
            boolean lecternOpen = i >= openedAt && i < closedAt;

            if (packet instanceof ClientboundContainerSetContentPacket content && content.getContainerId() == INVENTORY_MENU) {
                count = content.getItems().get(9).getCount();
            } else if (packet instanceof ClientboundContainerSetSlotPacket update && update.getSlot() == 9) {
                if (clientAcceptsSlot9(update.getContainerId(), lecternOpen)) {
                    count = update.getItem().getCount();
                }
            }
        }

        return count;
    }

    /** While another menu is open, the client ignores updates to its inventory menu, except those to the hotbar. */
    private static boolean clientAcceptsSlot9(int menu, boolean lecternOpen) {
        if (menu == ClientboundContainerSetSlotPacket.PLAYER_INVENTORY) {
            return true;
        }

        return menu == INVENTORY_MENU && (InventoryMenu.isHotbarSlot(9) || !lecternOpen);
    }
}
