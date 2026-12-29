package dev.networked.selftest;

import dev.networked.server.lane.PlayerLane;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket.Action;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** FTB Ultimine on a moving ship. Only registered when both mods are loaded. */
@PrefixGameTestTemplate(false)
public final class ShipUltimineTests {
    @GameTest(templateNamespace = "networkedselftest", template = "empty", batch = "shipultimine", timeoutTicks = 200)
    public static void veinOnAMovingShip(GameTestHelper h) {
        UltimineTests.repairArchitectury();
        Ship ship = new Ship(h, new Vec3(8, 0, 0));
        List<BlockPos> vein = BlockPos.betweenClosedStream(3, 1, 7, 5, 3, 7).map(BlockPos::immutable).toList();
        vein.forEach(pos -> ship.set(pos.getX(), pos.getY(), pos.getZ(), Blocks.COAL_ORE.defaultBlockState()));
        MockClient c = new MockClient(h.getLevel(), "shipminer", ship.inWorld(ship.aboard(4.5, 1, 4.5)));
        c.letServerTick();
        ItemStack pickaxe = new ItemStack(Items.IRON_PICKAXE);
        c.player.getInventory().setItem(0, pickaxe);
        for (int i = 0; i < 2; i++) {
            Vec3 at = ship.aboard(4.5, 1, 4.5);
            c.send(new ServerboundMovePlayerPacket.PosRot(at.x, at.y, at.z, 0, 0, true)); // Towards the vein
        }
        BlockPos target = ship.block(4, 2, 7);
        h.startSequence().thenIdle(20).thenExecute(() -> {
            PlayerLane.useEverySafePoint(true);
            c.send(UltimineTests.keyPacket(true));
            c.send(new ServerboundPlayerActionPacket(Action.START_DESTROY_BLOCK, target, Direction.NORTH, 1));
            c.awaitNetwork();
            PlayerLane.safePoint(h.getLevel());
            UltimineTests.sleep(350); // Early, and the key is let go at once
            c.send(new ServerboundPlayerActionPacket(Action.STOP_DESTROY_BLOCK, target, Direction.NORTH, 2));
            c.send(UltimineTests.keyPacket(false));
            c.awaitNetwork();
            PlayerLane.safePoint(h.getLevel());
            UltimineTests.sleep(500);
        }).thenIdle(3).thenExecute(() -> {
            PlayerLane.useEverySafePoint(false);
            long left = vein.stream().filter(pos -> !ship.get(pos.getX(), pos.getY(), pos.getZ()).isAir()).count();
            List<ItemEntity> lying = h.getLevel().getEntitiesOfClass(ItemEntity.class, ship.surroundings(), e -> e.getItem().is(Items.COAL));
            int coal = c.count(Items.COAL) + lying.stream().mapToInt(e -> e.getItem().getCount()).sum();
            lying.forEach(ItemEntity::discard);
            c.leave();
            ship.remove();
            h.assertTrue(left == 0 && coal == 9 && pickaxe.getDamageValue() == 9,
                    left + " ores left, " + coal + " coal and " + pickaxe.getDamageValue() + " wear");
        }).thenSucceed();
    }
}
