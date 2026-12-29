package dev.networked.selftest;

import dev.networked.server.lane.PlayerLane;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.sublevel.SubLevel;
import dev.ryanhcode.sable.sublevel.storage.SubLevelRemovalReason;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Create Aeronautics itself. Create refuses to load in a development environment, so this only runs in a real pack. */
@PrefixGameTestTemplate(false)
public final class AeronauticsTests {
    private static Block block(String id) {
        return BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse(id)).orElseThrow();
    }

    /** A new ship appears between two entities of the tick, next to one that is already flying. */
    @GameTest(templateNamespace = "networkedselftest", template = "empty", batch = "aeronautics1", timeoutTicks = 300)
    public static void assemblingAShipInTheMiddleOfATick(GameTestHelper h) throws ReflectiveOperationException {
        ShipTests.Voyage v = new ShipTests.Voyage(h, new Vec3(8, 0, 0));
        BlockPos planks = BlockPos.containing(v.ship.inWorld(v.ship.aboard(4.5, 0.5, -20)));
        BlockPos assembler = planks.above();
        BlockPos.betweenClosed(planks.offset(-2, -1, -2), planks.offset(2, -1, 2)).forEach(pos -> h.getLevel().setBlockAndUpdate(pos, Blocks.GLASS.defaultBlockState()));
        h.getLevel().setBlockAndUpdate(planks, Blocks.OAK_PLANKS.defaultBlockState());
        h.getLevel().setBlockAndUpdate(assembler, block("simulated:physics_assembler").defaultBlockState().setValue(BlockStateProperties.ATTACH_FACE, AttachFace.FLOOR));
        MockClient c = new MockClient(h.getLevel(), "builder", Vec3.atBottomCenterOf(planks.offset(1, 0, 1)));
        v.crew.add(c);
        CustomPacketPayload assemble = (CustomPacketPayload) Class.forName("dev.simulated_team.simulated.network.packets.AssemblePacket")
                .getConstructor(BlockPos.class).newInstance(assembler);
        SubLevelContainer ships = SubLevelContainer.getContainer(h.getLevel());
        List<SubLevel> before = new ArrayList<>();
        boolean[] done = new boolean[1];
        h.startSequence().thenIdle(20).thenExecute(() -> {
            before.addAll(ships.getAllSubLevels());
            PlayerLane.useEverySafePoint(true);
            v.midTick = () -> {
                if (!done[0]) {
                    done[0] = true;
                    c.send(new ServerboundCustomPayloadPacket(assemble));
                    c.awaitNetwork();
                }
            };
        }).thenIdle(10).thenExecute(() -> {
            List<SubLevel> added = new ArrayList<>(ships.getAllSubLevels());
            added.removeAll(before);
            BlockState left = h.getLevel().getBlockState(assembler);
            boolean flying = v.ship.travelledPerTick() > 0.3;
            added.forEach(ship -> ships.removeSubLevel(ship, SubLevelRemovalReason.REMOVED));
            BlockPos.betweenClosed(planks.offset(-2, -1, -2), planks.offset(2, 2, 2)).forEach(pos -> h.getLevel().setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState()));
            v.end();
            h.assertTrue(done[0] && added.size() == 1 && left.isAir() && flying,
                    "Sent: " + done[0] + ", new ships: " + added.size() + ", left behind: " + left + ", the other still flies: " + flying);
        }).thenSucceed();
    }

    /** A seat's own entity belongs to the ship, and carries the player. */
    @GameTest(templateNamespace = "networkedselftest", template = "empty", batch = "aeronautics2", timeoutTicks = 300)
    public static void sittingInASeatOnAShip(GameTestHelper h) {
        ShipTests.Voyage v = new ShipTests.Voyage(h, new Vec3(8, 0, 0));
        v.ship.radiansPerSecond = 0.5;
        v.ship.set(6, 1, 4, block("create:white_seat").defaultBlockState());
        BlockPos seat = v.ship.block(6, 1, 4);
        MockClient c = v.join("captain", new Vec3(4.5, 1, 4.5));
        Vec3[] place = new Vec3[1];
        double[] worst = new double[1];
        int[] ticks = new int[1];
        var sequence = h.startSequence().thenIdle(20).thenExecute(() ->
                c.send(new ServerboundUseItemOnPacket(InteractionHand.MAIN_HAND, new BlockHitResult(Vec3.atCenterOf(seat), Direction.UP, seat, false), 1))
        ).thenIdle(3).thenExecute(() -> {
            h.assertTrue(c.player.isPassenger(), "The player did not sit down");
            place[0] = v.onRaft(c.player);
            ticks[0] = c.player.tickCount;
            v.midTick = () -> UltimineTests.sleep(150);
        });
        for (int i = 0; i < 20; i++) {
            sequence.thenExecuteAfter(1, () -> worst[0] = Math.max(worst[0], v.onRaft(c.player).subtract(place[0]).length()));
        }
        sequence.thenExecute(() -> {
            int got = c.player.tickCount - ticks[0];
            boolean seated = c.player.isPassenger();
            v.end();
            h.assertTrue(got > 30, "The player got only " + got + " ticks");
            h.assertTrue(seated && worst[0] < 0.05, "Seated: " + seated + ", moved %.2f blocks in the seat from %s".formatted(worst[0], place[0]));
        }).thenSucceed();
    }
}
