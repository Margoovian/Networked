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
import net.minecraft.client.gui.screens.AccessibilityOnboardingScreen;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.TitleScreen;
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
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.slf4j.Logger;

/**
 * Mines three dirt blocks in a real client, over a real connection to a separate server thread, under several kinds of
 * lag. Whenever a block comes back, it is mined again, as a player would.
 */
public final class ClientMiningTest {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int TIMEOUT_MILLIS = 15_000;
    private static final int SETTLE_MILLIS = 1_500;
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

    private final Map<BlockPos, Boolean> lastSeenSolid = new HashMap<>();
    private final List<String> results = new ArrayList<>();
    private final Map<String, Long> clientTimes = new HashMap<>();
    private int failures;
    private int index = -1;
    private boolean worldRequested;
    private boolean running;
    private long readyAt;
    private long startedAt;
    private long allGoneAt;
    private int reappeared;
    private int mined;
    private boolean stuttered;
    private int pending;
    private int lastPendingId;
    private long lastClientTickAt;
    private long longestClientTick;
    private volatile long longestServerTick;
    private long lastServerTickAt;
    private long lastBreakAt;
    private volatile long serverDoneAt;
    private volatile boolean refuse;

    @SubscribeEvent
    public void onClientTick(ClientTickEvent.Post event) throws ReflectiveOperationException, InterruptedException {
        Minecraft minecraft = Minecraft.getInstance();
        if (!this.worldRequested) {
            if (minecraft.getOverlay() == null && (minecraft.screen instanceof TitleScreen || minecraft.screen instanceof AccessibilityOnboardingScreen)) {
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
        if (this.index < 0) {
            this.prepare(minecraft, 0, now + 3_000);
        } else if (!this.running) {
            if (now >= this.readyAt && BLOCKS.stream().noneMatch(pos -> minecraft.level.getBlockState(pos).isAir()) && minecraft.player.onGround()) {
                gameModeField("destroyDelay").setInt(minecraft.gameMode, 0); // Left over from the last scenario.
                this.lastClientTickAt = now;
                this.running = true;
                this.startedAt = now;
            }
        } else {
            this.mine(minecraft, now);
        }
    }

    private void mine(Minecraft minecraft, long now) throws ReflectiveOperationException, InterruptedException {
        Scenario scenario = SCENARIOS.get(this.index);
        this.countPending(minecraft);
        this.longestClientTick = Math.max(this.longestClientTick, now - this.lastClientTickAt);
        this.lastClientTickAt = now;
        BlockPos target = null;
        for (BlockPos pos : BLOCKS) {
            boolean solid = !minecraft.level.getBlockState(pos).isAir();
            Boolean before = this.lastSeenSolid.put(pos, solid);
            if (before != null && !before && solid) {
                this.reappeared++;
            } else if (before != null && before && !solid) {
                this.mined++;
            }
            if (solid && target == null) {
                target = pos;
            }
        }
        long elapsed = now - this.startedAt;
        if (target == null) {
            if (this.allGoneAt == 0) {
                this.allGoneAt = elapsed;
            }
            if (this.serverDoneAt != 0 && elapsed - this.allGoneAt > SETTLE_MILLIS) {
                this.finish(minecraft, now, "cleared");
                return;
            }
        } else {
            this.allGoneAt = 0;
            // With a server that refuses everything, one attempt per block is enough.
            if (!scenario.refuse() || this.mined < BLOCKS.size()) {
                if (scenario.stutter() && !this.stuttered && target.equals(BLOCKS.getLast()) && gameModeField("destroyDelay").getInt(minecraft.gameMode) == 0) {
                    this.stuttered = true;
                    Thread.sleep(400);
                }
                minecraft.gameMode.continueDestroyBlock(target, Direction.UP);
                if (BLOCKS.stream().allMatch(pos -> minecraft.level.getBlockState(pos).isAir())) {
                    this.allGoneAt = elapsed;
                }
                if (scenario.rush() && minecraft.gameMode.isDestroying()) {
                    gameModeField("destroyProgress").setFloat(minecraft.gameMode, 0.99F);
                }
            } else if (this.reappeared == BLOCKS.size()) {
                this.finish(minecraft, now, "refused");
                return;
            }
        }
        if (elapsed > TIMEOUT_MILLIS) {
            this.finish(minecraft, now, "TIMED OUT");
        }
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

    private void finish(Minecraft minecraft, long now, String outcome) {
        this.results.add(String.format("%-28s | %-9s | client clear %5d ms | server clear %5d ms | reappeared %d | pending %d | longest tick: client %d ms, server %d ms",
                SCENARIOS.get(this.index).name(), outcome, this.allGoneAt, this.serverDoneAt == 0 ? 0 : this.serverDoneAt - this.startedAt, this.reappeared,
                this.pending, this.longestClientTick, this.longestServerTick));
        LOGGER.info("NETWORKED_TEST {}", this.results.getLast());
        Scenario scenario = SCENARIOS.get(this.index);
        this.clientTimes.put(scenario.name(), this.allGoneAt);
        if (!outcome.equals(scenario.refuse() ? "refused" : "cleared") || scenario.networked() && !scenario.refuse() && this.reappeared > 0) {
            this.fail(scenario.name() + " went wrong");
        }
        if (this.index + 1 < SCENARIOS.size()) {
            this.prepare(minecraft, this.index + 1, now + 1_500);
        } else {
            this.results.forEach(line -> LOGGER.info("NETWORKED_TEST SUMMARY {}", line));
            LagSimulator.setTickLag(0);
            if (this.clientTimes.get("5 TPS, Networked") > this.clientTimes.get("5 TPS, vanilla") / 2) {
                this.fail("Networked is not clearly faster than vanilla at 5 TPS");
            }
            LOGGER.info("NETWORKED_TEST SUMMARY {}", this.failures == 0 ? "PASS" : "FAIL: " + this.failures + " problems");
            RaceProcess.stop(minecraft, this.failures > 0);
        }
    }

    private void fail(String reason) {
        this.failures++;
        LOGGER.error("NETWORKED_TEST FAIL: {}", reason);
    }

    private void prepare(Minecraft minecraft, int next, long readyAt) {
        Scenario scenario = SCENARIOS.get(next);
        this.index = next;
        this.running = false;
        this.readyAt = readyAt;
        this.allGoneAt = 0;
        this.reappeared = 0;
        this.mined = 0;
        this.pending = 0;
        this.stuttered = false;
        this.longestClientTick = 0;
        this.lastSeenSolid.clear();
        MinecraftServer server = minecraft.getSingleplayerServer();
        server.execute(() -> {
            ServerSettings.setAll(scenario.networked());
            LagSimulator.setTickLag(scenario.tickLag());
            LagSimulator.setPing(server, scenario.ping());
            this.refuse = scenario.refuse();
            ServerLevel level = server.overworld();
            BLOCKS.forEach(pos -> level.setBlockAndUpdate(pos, Blocks.DIRT.defaultBlockState()));
            server.getPlayerList().getPlayers().forEach(player -> {
                player.getInventory().clearContent();
                player.teleportTo(0.5, Y, 0.5);
            });
            this.serverDoneAt = 0;
            this.longestServerTick = 0;
        });
    }

    @SubscribeEvent
    public void onServerTick(ServerTickEvent.Post event) {
        long now = Util.getMillis();
        if (this.running) {
            this.longestServerTick = Math.max(this.longestServerTick, now - this.lastServerTickAt);
            if (this.serverDoneAt == 0 && BLOCKS.stream().allMatch(pos -> event.getServer().overworld().getBlockState(pos).isAir())) {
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
        rules.getRule(GameRules.RULE_DOBLOCKDROPS).set(false, null); // Picking up dirt changes the held item, which restarts the dig.
        LevelSettings settings = new LevelSettings("Networked self-test", GameType.SURVIVAL, false, Difficulty.PEACEFUL, true, rules, WorldDataConfiguration.DEFAULT);
        minecraft.createWorldOpenFlows().createFreshLevel(
                "selftest-" + System.currentTimeMillis(), settings, new WorldOptions(0L, false, false),
                registries -> registries.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).createWorldDimensions(),
                minecraft.screen);
    }
}
