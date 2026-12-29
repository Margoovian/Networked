package dev.networked.selftest;

import com.mojang.logging.LogUtils;
import java.util.Collection;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestBatch;
import net.minecraft.gametest.framework.GameTestBatchFactory;
import net.minecraft.gametest.framework.GameTestInfo;
import net.minecraft.gametest.framework.GameTestRegistry;
import net.minecraft.gametest.framework.GameTestRunner;
import net.minecraft.gametest.framework.GameTestTicker;
import net.minecraft.gametest.framework.MultipleTestTracker;
import net.minecraft.gametest.framework.StructureGridSpawner;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.slf4j.Logger;

/**
 * Runs the game tests on a normal dedicated server with {@code /networkedtests}. NeoForge only offers them in a development
 * environment, where some big mods refuse to load.
 */
final class PackTests {
    private static final Logger LOGGER = LogUtils.getLogger();

    /** Far away from everything else in the world. */
    private static final BlockPos FIRST_STRUCTURE = new BlockPos(100_000, -59, 100_000);

    private static final int STRUCTURES_PER_ROW = 8;

    private MultipleTestTracker tracker;

    @SubscribeEvent
    void onRegisterCommands(RegisterCommandsEvent event) {
        var command = Commands.literal("networkedtests")
                .requires(source -> source.hasPermission(4))
                .executes(context -> {
                    this.start(context.getSource().getServer().overworld());
                    return 1;
                });

        event.getDispatcher().register(command);
    }

    private void start(ServerLevel level) {
        if (GameTestRegistry.getAllTestFunctions().isEmpty()) {
            registerTests();
        }

        Collection<GameTestBatch> batches = GameTestBatchFactory.fromTestFunction(GameTestRegistry.getAllTestFunctions(), level);
        StructureGridSpawner spawner = new StructureGridSpawner(FIRST_STRUCTURE, STRUCTURES_PER_ROW, false);
        GameTestRunner runner = GameTestRunner.Builder.fromBatches(batches, level).newStructureSpawner(spawner).build();

        this.tracker = new MultipleTestTracker(runner.getTestInfos());
        runner.start();
    }

    private static void registerTests() {
        Class<?>[] ownTests = {
            ClaimGameTests.class,
            ClaimSmokeTests.class,
            LaneGameTests.class,
            MenuTests.class,
            MiningGameTests.class,
            RegressionTests.class
        };

        for (Class<?> tests : ownTests) {
            GameTestRegistry.register(tests);
        }

        SelfTestMod.testsForOtherMods().forEach(GameTestRegistry::register);
    }

    @SubscribeEvent
    void onServerTick(ServerTickEvent.Post event) {
        if (this.tracker == null) {
            return;
        }

        GameTestTicker.SINGLETON.tick();

        if (this.tracker.isDone()) {
            LOGGER.info("NETWORKED_TESTS SUMMARY {} tests, {} failed", this.tracker.getTotalCount(), this.tracker.getFailedRequiredCount());

            for (GameTestInfo failed : this.tracker.getFailedRequired()) {
                LOGGER.error("NETWORKED_TESTS FAIL {}", failed.getTestName(), failed.getError());
            }

            this.tracker = null;
        }
    }
}
