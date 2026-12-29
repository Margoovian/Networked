package dev.networked.selftest;

import com.mojang.logging.LogUtils;
import dev.networked.client.mining.PredictionState;
import dev.networked.client.mixin.ClientLevelAccessor;
import dev.networked.server.dev.LagSimulator;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.multiplayer.prediction.BlockStatePredictionHandler;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import org.slf4j.Logger;

/**
 * Mines three dirt blocks in a real client, over a real connection to a separate server thread, under several kinds of
 * lag. Whenever a block comes back, it is mined again, as a player would.
 */
public final class ClientMiningTest {
    private static final Logger LOGGER = LogUtils.getLogger();

    private static final int TIMEOUT_MILLIS = 15_000;
    private static final int SETTLE_MILLIS = 1_500;
    private static final int STUTTER_MILLIS = 400;
    private static final int FIRST_PAUSE_MILLIS = 3_000;
    private static final int PAUSE_MILLIS = 1_500;
    private static final float ALMOST_BROKEN = 0.99F;

    private static final int Y = -60;
    private static final List<BlockPos> BLOCKS = List.of(new BlockPos(2, Y, -1), new BlockPos(2, Y, 0), new BlockPos(2, Y, 1));

    /**
     * @param rush    the client finishes each block almost at once, which forces the server to answer "pending"
     * @param refuse  the server cancels every break, which forces it to answer "rejected"
     * @param stutter the client freezes for 400 ms before it starts the last block and then catches up, so the server sees
     *                that block finished too early
     */
    private record Scenario(String name, boolean networked, int tickLag, int ping, boolean rush, boolean refuse, boolean stutter) {}

    private static final List<Scenario> SCENARIOS = List.of(
            new Scenario("no lag, vanilla", false, 0, 0, false, false, false),
            new Scenario("no lag, Networked", true, 0, 0, false, false, false),
            new Scenario("5 TPS, vanilla", false, 200, 0, false, false, false),
            new Scenario("5 TPS, Networked", true, 200, 0, false, false, false),
            new Scenario("5 TPS + 200ms ping, vanilla", false, 200, 200, false, false, false),
            new Scenario("5 TPS + 200ms ping, Networked", true, 200, 200, false, false, false),
            new Scenario("client stutter, Networked", true, 0, 0, false, false, true),
            new Scenario("pending answers, Networked", true, 0, 0, true, false, false),
            new Scenario("rejected answers, Networked", true, 0, 0, true, true, false));

    private final List<String> results = new ArrayList<>();
    private final Map<String, Long> clientTimes = new HashMap<>();
    private int failures;

    private boolean worldRequested;
    private int scenarioIndex = -1;
    private long readyAt;
    private boolean running;
    private long startedAt;

    // For the scenario that is running, as the client sees it
    private final Map<BlockPos, Boolean> lastSeenSolid = new HashMap<>();
    private long allGoneAt;
    private int reappeared;
    private int mined;
    private boolean stuttered;
    private int pending;
    private int lastPendingId;
    private long lastClientTickAt;
    private long longestClientTick;

    // Written by the server thread
    private volatile long longestServerTick;
    private long lastServerTickAt;
    private long lastBreakAt;
    private volatile long serverDoneAt;
    private volatile boolean refuse;

    @SubscribeEvent
    public void onClientTick(TickEvent.ClientTickEvent event) throws ReflectiveOperationException, InterruptedException {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }

        Minecraft minecraft = Minecraft.getInstance();

        if (!this.worldRequested) {
            if (RaceProcess.atTitle(minecraft)) {
                this.worldRequested = true;
                createWorld(minecraft);
            }

            return;
        }

        if (minecraft.player == null || minecraft.level == null || minecraft.getSingleplayerServer() == null) {
            return;
        }

        // An open screen stops the real mouse from interrupting the scripted mining. Chat does not pause the game.
        if (!(minecraft.screen instanceof ChatScreen)) {
            minecraft.setScreen(new ChatScreen(""));
        }

        long now = Util.getMillis();

        if (this.scenarioIndex < 0) {
            this.prepare(minecraft, 0, now + FIRST_PAUSE_MILLIS);
        } else if (this.running) {
            this.mine(minecraft, now);
        } else if (now >= this.readyAt && sceneIsReady(minecraft)) {
            this.startMining(minecraft, now);
        }
    }

    private static boolean sceneIsReady(Minecraft minecraft) {
        return BLOCKS.stream().noneMatch(position -> minecraft.level.getBlockState(position).isAir()) && minecraft.player.onGround();
    }

    private void startMining(Minecraft minecraft, long now) throws ReflectiveOperationException {
        // Left over from the last scenario.
        gameModeField("destroyDelay").setInt(minecraft.gameMode, 0);

        this.lastClientTickAt = now;
        this.running = true;
        this.startedAt = now;
    }

    /** One client tick of a running scenario. */
    private void mine(Minecraft minecraft, long now) throws ReflectiveOperationException, InterruptedException {
        Scenario scenario = SCENARIOS.get(this.scenarioIndex);
        this.countPending(minecraft);
        this.longestClientTick = Math.max(this.longestClientTick, now - this.lastClientTickAt);
        this.lastClientTickAt = now;

        BlockPos target = this.findTarget(minecraft);
        long elapsed = now - this.startedAt;

        if (target == null) {
            if (this.allGoneAt == 0) {
                this.allGoneAt = elapsed;
            }

            if (this.serverDoneAt != 0 && elapsed - this.allGoneAt > SETTLE_MILLIS) {
                this.finishScenario(minecraft, now, "cleared");
                return;
            }
        } else {
            this.allGoneAt = 0;

            // With a server that refuses everything, one attempt per block is enough.
            if (!scenario.refuse() || this.mined < BLOCKS.size()) {
                this.dig(minecraft, scenario, target, elapsed);
            } else if (this.reappeared == BLOCKS.size()) {
                this.finishScenario(minecraft, now, "refused");
                return;
            }
        }

        if (elapsed > TIMEOUT_MILLIS) {
            this.finishScenario(minecraft, now, "TIMED OUT");
        }
    }

    /** Returns the first block that is still there, or null. Also counts the ones that went or came back since the last tick. */
    private BlockPos findTarget(Minecraft minecraft) {
        BlockPos target = null;

        for (BlockPos position : BLOCKS) {
            boolean solid = !minecraft.level.getBlockState(position).isAir();
            Boolean wasSolid = this.lastSeenSolid.put(position, solid);

            if (wasSolid != null && !wasSolid && solid) {
                this.reappeared++;
            } else if (wasSolid != null && wasSolid && !solid) {
                this.mined++;
            }

            if (solid && target == null) {
                target = position;
            }
        }

        return target;
    }

    private void dig(Minecraft minecraft, Scenario scenario, BlockPos target, long elapsed) throws ReflectiveOperationException, InterruptedException {
        boolean stutterDue = scenario.stutter() && !this.stuttered && target.equals(BLOCKS.get(BLOCKS.size() - 1));

        // Only once the client may start the block, so that the freeze comes right before it.
        if (stutterDue && gameModeField("destroyDelay").getInt(minecraft.gameMode) == 0) {
            this.stuttered = true;
            Thread.sleep(STUTTER_MILLIS);
        }

        minecraft.gameMode.continueDestroyBlock(target, Direction.UP);

        if (allGone(minecraft.level)) {
            this.allGoneAt = elapsed;
        }

        if (scenario.rush() && minecraft.gameMode.isDestroying()) {
            gameModeField("destroyProgress").setFloat(minecraft.gameMode, ALMOST_BROKEN);
        }
    }

    private static boolean allGone(Level level) {
        return BLOCKS.stream().allMatch(position -> level.getBlockState(position).isAir());
    }

    /** Counts blocks the server said it had not finished yet. An honest client only sees any after a stutter. */
    private void countPending(Minecraft minecraft) {
        BlockStatePredictionHandler predictions = ((ClientLevelAccessor) minecraft.level).networked$predictionHandler();
        int id = predictions.currentSequence();

        if (id != this.lastPendingId && ((PredictionState) predictions).networked$ledger().isPending(id)) {
            this.lastPendingId = id;
            this.pending++;
        }
    }

    private static Field gameModeField(String name) throws ReflectiveOperationException {
        Field field = MultiPlayerGameMode.class.getDeclaredField(name);
        field.setAccessible(true);

        return field;
    }

    private void finishScenario(Minecraft minecraft, long now, String outcome) {
        Scenario scenario = SCENARIOS.get(this.scenarioIndex);
        this.recordResult(scenario, outcome);

        String expectedOutcome = scenario.refuse() ? "refused" : "cleared";
        boolean blocksCameBack = scenario.networked() && !scenario.refuse() && this.reappeared > 0;

        if (!outcome.equals(expectedOutcome) || blocksCameBack) {
            this.fail(scenario.name() + " went wrong");
        }

        if (this.scenarioIndex + 1 < SCENARIOS.size()) {
            this.prepare(minecraft, this.scenarioIndex + 1, now + PAUSE_MILLIS);
        } else {
            this.finishTest(minecraft);
        }
    }

    private void recordResult(Scenario scenario, String outcome) {
        long serverClearMillis = this.serverDoneAt == 0 ? 0 : this.serverDoneAt - this.startedAt;
        String format = "%-28s | %-9s | client clear %5d ms | server clear %5d ms | reappeared %d | pending %d"
                + " | longest tick: client %d ms, server %d ms";

        String result = String.format(
                format,
                scenario.name(),
                outcome,
                this.allGoneAt,
                serverClearMillis,
                this.reappeared,
                this.pending,
                this.longestClientTick,
                this.longestServerTick);

        this.results.add(result);
        LOGGER.info("NETWORKED_TEST {}", result);
        this.clientTimes.put(scenario.name(), this.allGoneAt);
    }

    private void finishTest(Minecraft minecraft) {
        this.results.forEach(result -> LOGGER.info("NETWORKED_TEST SUMMARY {}", result));
        LagSimulator.setTickLag(0);

        if (this.clientTimes.get("5 TPS, Networked") > this.clientTimes.get("5 TPS, vanilla") / 2) {
            this.fail("Networked is not clearly faster than vanilla at 5 TPS");
        }

        String verdict = this.failures == 0 ? "PASS" : "FAIL: " + this.failures + " problems";
        LOGGER.info("NETWORKED_TEST SUMMARY {}", verdict);
        RaceProcess.stop(minecraft, this.failures > 0);
    }

    private void fail(String reason) {
        this.failures++;
        LOGGER.error("NETWORKED_TEST FAIL: {}", reason);
    }

    private void prepare(Minecraft minecraft, int nextIndex, long readyAt) {
        this.scenarioIndex = nextIndex;
        this.running = false;
        this.readyAt = readyAt;

        this.allGoneAt = 0;
        this.reappeared = 0;
        this.mined = 0;
        this.pending = 0;
        this.stuttered = false;
        this.longestClientTick = 0;
        this.lastSeenSolid.clear();

        Scenario scenario = SCENARIOS.get(nextIndex);
        MinecraftServer server = minecraft.getSingleplayerServer();
        server.execute(() -> this.prepareServer(server, scenario));
    }

    /** Server thread. */
    private void prepareServer(MinecraftServer server, Scenario scenario) {
        ServerSettings.setAll(scenario.networked());
        LagSimulator.setTickLag(scenario.tickLag());
        LagSimulator.setPing(server, scenario.ping());
        this.refuse = scenario.refuse();

        ServerLevel level = server.overworld();

        for (BlockPos position : BLOCKS) {
            level.setBlockAndUpdate(position, Blocks.DIRT.defaultBlockState());
        }

        server.getPlayerList().getPlayers().forEach(player -> {
            player.getInventory().clearContent();
            player.teleportTo(0.5, Y, 0.5);
        });

        this.serverDoneAt = 0;
        this.longestServerTick = 0;
    }

    @SubscribeEvent
    public void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }

        long now = Util.getMillis();

        if (this.running) {
            this.longestServerTick = Math.max(this.longestServerTick, now - this.lastServerTickAt);

            if (this.serverDoneAt == 0 && allGone(event.getServer().overworld())) {
                this.serverDoneAt = this.lastBreakAt;
            }
        }

        this.lastServerTickAt = now;
    }

    @SubscribeEvent
    public void onBreak(BlockEvent.BreakEvent event) {
        this.lastBreakAt = Util.getMillis();

        if (this.refuse) {
            event.setCanceled(true);
        }
    }

    private static void createWorld(Minecraft minecraft) {
        minecraft.options.pauseOnLostFocus = false;
        minecraft.options.getSoundSourceOptionInstance(SoundSource.MASTER).set(0.0);

        GameRules rules = new GameRules();
        rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, null);
        // Picking up dirt changes the held item, which restarts the dig.
        rules.getRule(GameRules.RULE_DOBLOCKDROPS).set(false, null);

        LevelSettings settings = new LevelSettings(
                "Networked self-test",
                GameType.SURVIVAL,
                false,
                Difficulty.PEACEFUL,
                true,
                rules,
                WorldDataConfiguration.DEFAULT);

        minecraft.createWorldOpenFlows().createFreshLevel(
                "selftest-" + System.currentTimeMillis(),
                settings,
                new WorldOptions(0L, false, false),
                registries -> registries.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).createWorldDimensions());
    }
}
