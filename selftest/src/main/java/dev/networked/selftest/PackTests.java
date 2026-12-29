package dev.networked.selftest;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestInfo;
import net.minecraft.gametest.framework.GameTestRunner;
import net.minecraft.gametest.framework.GameTestTicker;
import net.minecraft.gametest.framework.MultipleTestTracker;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Rotation;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import org.slf4j.Logger;

/**
 * Runs the game tests on a normal dedicated server with {@code /networkedtests}. Forge only offers them in a development
 * environment, where some big mods refuse to load.
 */
public final class PackTests {
    private static final Logger LOGGER = LogUtils.getLogger();

    /** Far away from everything else in the world. */
    private static final BlockPos FIRST_STRUCTURE = new BlockPos(100_000, -59, 100_000);

    private static final int STRUCTURES_PER_ROW = 8;

    private MultipleTestTracker tracker;

    @SubscribeEvent
    public void onRegisterCommands(RegisterCommandsEvent event) {
        var command = Commands.literal("networkedtests")
                .requires(source -> source.hasPermission(4))
                .executes(context -> {
                    this.start(context.getSource().getServer().overworld());
                    return 1;
                });

        event.getDispatcher().register(command);
    }

    private void start(ServerLevel level) {
        Collection<GameTestInfo> tests = GameTestRunner.runTestBatches(
                ScannedTests.batchesOf(testClasses()),
                FIRST_STRUCTURE,
                Rotation.NONE,
                level,
                GameTestTicker.SINGLETON,
                STRUCTURES_PER_ROW);

        this.tracker = new MultipleTestTracker(tests);
    }

    private static List<Class<?>> testClasses() {
        List<Class<?>> classes = new ArrayList<>(List.of(
                ClaimGameTests.class,
                ClaimSmokeTests.class,
                LaneGameTests.class,
                MenuTests.class,
                MiningGameTests.class,
                RegressionTests.class));

        classes.addAll(SelfTestMod.testsForOtherMods());
        return classes;
    }

    @SubscribeEvent
    public void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }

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
