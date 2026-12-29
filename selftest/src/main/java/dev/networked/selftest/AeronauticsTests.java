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
import net.minecraft.server.level.ServerLevel;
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
    private static final String NETWORKED = "networkedselftest";

    /** In blocks per second. */
    private static final Vec3 FAST = new Vec3(8, 0, 0);

    private static Block block(String id) {
        return BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse(id)).orElseThrow();
    }

    private static void fill(ServerLevel level, BlockPos from, BlockPos to, Block block) {
        BlockPos.betweenClosed(from, to).forEach(position -> level.setBlockAndUpdate(position, block.defaultBlockState()));
    }

    /** A new ship appears between two entities of the tick, next to one that is already flying. */
    @GameTest(templateNamespace = NETWORKED, template = "empty", batch = "aeronautics1", timeoutTicks = 300)
    public static void assemblingAShipInTheMiddleOfATick(GameTestHelper helper) throws ReflectiveOperationException {
        ServerLevel level = helper.getLevel();
        ShipTests.Voyage voyage = new ShipTests.Voyage(helper, FAST);
        BlockPos planks = BlockPos.containing(voyage.ship.inWorld(voyage.ship.aboard(4.5, 0.5, -20)));
        BlockPos assembler = planks.above();
        placeUnassembledShip(level, planks, assembler);

        MockClient builder = new MockClient(level, "builder", Vec3.atBottomCenterOf(planks.offset(1, 0, 1)));
        voyage.crew.add(builder);
        CustomPacketPayload assemble = assemblePacket(assembler);

        SubLevelContainer ships = SubLevelContainer.getContainer(level);
        List<SubLevel> before = new ArrayList<>();
        boolean[] sent = new boolean[1];

        helper.startSequence()
                .thenIdle(20)
                .thenExecute(() -> {
                    before.addAll(ships.getAllSubLevels());
                    PlayerLane.useEverySafePoint(true);
                    voyage.midTick = () -> {
                        if (!sent[0]) {
                            sent[0] = true;
                            builder.send(new ServerboundCustomPayloadPacket(assemble));
                            builder.awaitNetwork();
                        }
                    };
                })
                .thenIdle(10)
                .thenExecute(() -> {
                    List<SubLevel> added = new ArrayList<>(ships.getAllSubLevels());
                    added.removeAll(before);
                    BlockState left = level.getBlockState(assembler);
                    boolean flying = voyage.ship.travelledPerTick() > 0.3;

                    added.forEach(ship -> ships.removeSubLevel(ship, SubLevelRemovalReason.REMOVED));
                    fill(level, planks.offset(-2, -1, -2), planks.offset(2, 2, 2), Blocks.AIR);
                    voyage.end();

                    helper.assertTrue(sent[0] && added.size() == 1 && left.isAir() && flying,
                            "Sent: " + sent[0] + ", new ships: " + added.size() + ", left behind: " + left
                                    + ", the other still flies: " + flying);
                })
                .thenSucceed();
    }

    /** One plank with an assembler on it, on a glass floor to stand on. */
    private static void placeUnassembledShip(ServerLevel level, BlockPos planks, BlockPos assembler) {
        fill(level, planks.offset(-2, -1, -2), planks.offset(2, -1, 2), Blocks.GLASS);
        level.setBlockAndUpdate(planks, Blocks.OAK_PLANKS.defaultBlockState());

        BlockState assemblerState = block("simulated:physics_assembler").defaultBlockState()
                .setValue(BlockStateProperties.ATTACH_FACE, AttachFace.FLOOR);
        level.setBlockAndUpdate(assembler, assemblerState);
    }

    /** What the client sends when someone uses the assembler. */
    private static CustomPacketPayload assemblePacket(BlockPos assembler) throws ReflectiveOperationException {
        Class<?> packetClass = Class.forName("dev.simulated_team.simulated.network.packets.AssemblePacket");
        return (CustomPacketPayload) packetClass.getConstructor(BlockPos.class).newInstance(assembler);
    }

    /** A seat's own entity belongs to the ship, and carries the player. */
    @GameTest(templateNamespace = NETWORKED, template = "empty", batch = "aeronautics2", timeoutTicks = 300)
    public static void sittingInASeatOnAShip(GameTestHelper helper) {
        ShipTests.Voyage voyage = new ShipTests.Voyage(helper, FAST);
        voyage.ship.radiansPerSecond = 0.5;
        voyage.ship.set(6, 1, 4, block("create:white_seat").defaultBlockState());
        BlockPos seat = voyage.ship.block(6, 1, 4);
        MockClient captain = voyage.join("captain", new Vec3(4.5, 1, 4.5));

        Vec3[] startPlace = new Vec3[1];
        int[] startTick = new int[1];
        double[] worstDrift = new double[1];

        var sequence = helper.startSequence()
                .thenIdle(20)
                .thenExecute(() -> {
                    BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(seat), Direction.UP, seat, false);
                    captain.send(new ServerboundUseItemOnPacket(InteractionHand.MAIN_HAND, hit, 1));
                })
                .thenIdle(3)
                .thenExecute(() -> {
                    helper.assertTrue(captain.player.isPassenger(), "The player did not sit down");
                    startPlace[0] = voyage.onRaft(captain.player);
                    startTick[0] = captain.player.tickCount;
                    voyage.midTick = () -> UltimineTests.sleep(150);
                });

        for (int i = 0; i < 20; i++) {
            sequence.thenExecuteAfter(1, () -> {
                double drift = voyage.onRaft(captain.player).subtract(startPlace[0]).length();
                worstDrift[0] = Math.max(worstDrift[0], drift);
            });
        }

        sequence
                .thenExecute(() -> {
                    int ticks = captain.player.tickCount - startTick[0];
                    boolean seated = captain.player.isPassenger();
                    voyage.end();

                    helper.assertTrue(ticks > 30, "The player got only " + ticks + " ticks");
                    helper.assertTrue(seated && worstDrift[0] < 0.05,
                            "Seated: " + seated + ", moved %.2f blocks in the seat from %s".formatted(worstDrift[0], startPlace[0]));
                })
                .thenSucceed();
    }
}
