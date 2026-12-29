package dev.networked.selftest;

import com.mojang.logging.LogUtils;
import java.util.List;
import net.minecraft.commands.CommandPermissionLevels;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestBatch;
import net.minecraft.gametest.framework.GameTestBatchFactory;
import net.minecraft.gametest.framework.GameTestInfo;
import net.minecraft.gametest.framework.GameTestInstance;
import net.minecraft.gametest.framework.GameTestRunner;
import net.minecraft.gametest.framework.MultipleTestTracker;
import net.minecraft.gametest.framework.StructureGridSpawner;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.slf4j.Logger;

/** Runs the game tests on a normal dedicated server with {@code /networkedtests}. */
final class PackTests {
    private static final Logger LOGGER = LogUtils.getLogger();

    /** Far away from everything else in the world. */
    private static final BlockPos FIRST_STRUCTURE = new BlockPos(100_000, -59, 100_000);

    private static final int STRUCTURES_PER_ROW = 8;

    private MultipleTestTracker tracker;

    @SubscribeEvent
    void onRegisterCommands(RegisterCommandsEvent event) {
        var command = Commands.literal("networkedtests")
                .requires(Commands.hasPermission(CommandPermissionLevels.LEVEL_OWNERS))
                .executes(context -> {
                    this.start(context.getSource().getServer().overworld());
                    return 1;
                });

        event.getDispatcher().register(command);
    }

    private void start(ServerLevel level) {
        List<Holder.Reference<GameTestInstance>> tests = level.registryAccess()
                .lookupOrThrow(Registries.TEST_INSTANCE)
                .listElements()
                .filter(test -> test.key().identifier().getNamespace().equals(GameTests.NAMESPACE))
                .toList();

        List<GameTestBatch> batches = GameTestBatchFactory.divideIntoBatches(tests, GameTestBatchFactory.DIRECT, level.getServer());
        StructureGridSpawner spawner = new StructureGridSpawner(dimension -> FIRST_STRUCTURE, STRUCTURES_PER_ROW, false);
        GameTestRunner runner = GameTestRunner.Builder.fromBatches(batches, level.getServer()).newStructureSpawner(spawner).build();

        this.tracker = new MultipleTestTracker(runner.getTestInfos());
        runner.start();
    }

    @SubscribeEvent
    void onServerTick(ServerTickEvent.Post event) {
        if (this.tracker == null) {
            return;
        }

        if (this.tracker.isDone()) {
            LOGGER.info("NETWORKED_TESTS SUMMARY {} tests, {} failed", this.tracker.getTotalCount(), this.tracker.getFailedRequiredCount());

            for (GameTestInfo failed : this.tracker.getFailedRequired()) {
                LOGGER.error("NETWORKED_TESTS FAIL {}", failed.id(), failed.getError());
            }

            this.tracker = null;
        }
    }
}
