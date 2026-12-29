package dev.networked.selftest;

import static dev.networked.selftest.ActionStage.*;

import dev.networked.client.ClientConfig;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BooleanSupplier;
import java.util.function.DoubleSupplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;

/**
 * Does many unrelated things in a real client on a slow server. Nothing in Networked knows about any of them, so this shows
 * whether it works in general.
 */
public final class ActionTest {
    /** The address of a dedicated server, or empty to test in singleplayer. */
    private static final String SERVER = System.getProperty("networked.stage.server", "");

    private static final int REPEATS = PLACES;
    private static final int STEP_LIMIT_MILLIS = 25_000;
    private static final int BOW_DRAW_MILLIS = 1_100;

    private static final int TITLE_WAIT_MICROS = 3_000_000;
    private static final int SCENE_SETTLE_MICROS = 1_500_000;
    private static final int PLACED_BLOCK_WATCH_MICROS = 300_000;
    private static final int DIRT_WATCH_MICROS = 1_500_000;
    private static final int NORMAL_TICK_MICROS = 50_000;

    /** The pause between two steps is a random part of exactly one slow tick, so that the steps are spread evenly over it. */
    private static final int MIN_PAUSE_MICROS = 50_000;
    private static final int MAX_PAUSE_MICROS = 250_000;

    /** An iron sword is ready again after 0.625 s, and a mob can be hurt again after 0.5 s. */
    private static final int HIT_INTERVAL_MICROS = 750_000;
    private static final int LAST_HIT_EXTRA_MICROS = 200_000;
    private static final int HITS = 4;

    private static final String CHEST_OPENS = "chest opens, ms";
    private static final String LEVER_FLIPS = "lever flips, ms";
    private static final String MOD_ANSWERS = "other mod's packet, ms";
    private static final String BLOCK_PLACED = "server places block, ms";
    private static final String MOB_FLINCHES = "mob flinches, ms";
    private static final String ITEM_TAKEN = "item picked up, ms";
    private static final String DIRT_MINED = "3 dirt mined, ms";
    private static final String REAPPEARED = "blocks that came back";
    private static final String SERVER_TPS = "server TPS";
    private static final String APPLE_EATEN = "apple eaten, ms";
    private static final String COOLDOWN = "ender pearl cooldown, ms";
    private static final String EFFECT = "2 s effect lasts, ms";
    private static final String DAMAGE = "damage of 4 sword hits";
    private static final String ARROW_SPEED = "arrow speed after 1.1 s";
    private static final String TIMER = "other mod's player timer, per s";

    private static final String NO_LAG_NETWORKED = "no lag, Networked";
    private static final String BUSY_NETWORKED = "busy 5 TPS, Networked";
    private static final String FROZEN_NETWORKED = "frozen 5 TPS, Networked";

    /** @param spread whether the lag comes from many slow entities, or in one piece that nothing can interrupt */
    private record Scenario(String name, boolean networked, int lag, boolean spread) {}

    private static final List<Scenario> SINGLEPLAYER_SCENARIOS = List.of(
            new Scenario("no lag, vanilla", false, 0, false),
            new Scenario(NO_LAG_NETWORKED, true, 0, false),
            new Scenario("busy 5 TPS, vanilla", false, 200, true),
            new Scenario(BUSY_NETWORKED, true, 200, true),
            new Scenario("frozen 5 TPS, vanilla", false, 200, false),
            new Scenario(FROZEN_NETWORKED, true, 200, false));

    /** On a dedicated server the lag is real, so both ways are measured twice in turn. */
    private static final List<Scenario> DEDICATED_SCENARIOS = List.of(
            new Scenario("Networked off", false, 0, false),
            new Scenario("Networked on", true, 0, false),
            new Scenario("Networked off, again", false, 0, false),
            new Scenario("Networked on, again", true, 0, false));

    private static final List<Scenario> SCENARIOS = SERVER.isEmpty() ? SINGLEPLAYER_SCENARIOS : DEDICATED_SCENARIOS;

    /** One thing to do. {@code done} is checked before every frame, and {@code result} is what gets recorded. */
    private record Step(String name, Runnable start, BooleanSupplier done, DoubleSupplier result, Runnable after) {}

    private static final Runnable NOTHING = () -> {};

    private final Minecraft minecraft = Minecraft.getInstance();

    /** Every measured value, by what was measured and then by the name of the scenario. */
    private final Map<String, Map<String, List<Double>>> results = new LinkedHashMap<>();
    private int failures;

    // Times are those of RaceProcess.now(), in microseconds, unless the name says otherwise.
    private long titleSince;
    private boolean started;
    private boolean finished;

    private int scenarioIndex = -1;
    private boolean ticksAsked;

    private final Queue<Step> steps = new ArrayDeque<>();
    private Step nextStep;
    private long startAt;
    private Step currentStep;
    private long stepStartedAt;
    private long resumeAt;

    // For the step that is running
    private int hits;
    private long nextHitAt;
    private float healthBefore;
    private boolean bowReleased;
    private long itemSeenAt;

    // For the mining step
    private boolean[] dirtGone;
    private long allGoneSince;
    private int reappeared;
    private int miningTick;

    // Told by the server
    private boolean ready;
    private int pigId;
    private long placedAt;
    private double arrowSpeed;
    private double cooldownMillis;
    private double playerTicksPerSecond;

    ActionTest() {
        RaceProcess.startWatchdog();
    }

    @SubscribeEvent
    public void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }

        if (!this.started) {
            this.startFromTitle();
            return;
        }

        if (this.minecraft.screen instanceof DisconnectedScreen && !this.finished) {
            this.finished = true;
            RaceProcess.LOGGER.error("NETWORKED_ACTION FAIL: disconnected");
            RaceProcess.stop(this.minecraft, true);
        }

        if (this.minecraft.player == null || this.finished) {
            return;
        }

        // Keeps the real mouse out.
        if (this.minecraft.screen == null) {
            this.minecraft.setScreen(new ChatScreen(""));
        }

        long now = RaceProcess.now();
        boolean busy = this.currentStep != null || this.nextStep != null;
        boolean pausing = now < this.resumeAt;
        boolean serverPreparing = this.scenarioIndex >= 0 && !this.ready;

        if (busy || pausing || serverPreparing) {
            return;
        }

        if (this.steps.isEmpty()) {
            this.leaveScenario();
            return;
        }

        this.nextStep = this.steps.remove();
        // Client and server tick in step in singleplayer, so start at a random moment instead of on a tick.
        this.startAt = now + ThreadLocalRandom.current().nextInt(NORMAL_TICK_MICROS);
    }

    /** Creates the world or joins the server, once the game has loaded. */
    private void startFromTitle() {
        if (SERVER.isEmpty()) {
            if (RaceProcess.atTitle(this.minecraft)) {
                this.started = true;
                RaceProcess.quiet(this.minecraft);
                createWorld(this.minecraft);
            }

            return;
        }

        if (this.minecraft.getOverlay() != null || this.minecraft.screen == null) {
            return;
        }

        // Other mods may show their own screens first.
        if (this.titleSince == 0) {
            this.titleSince = RaceProcess.now();
        }

        if (RaceProcess.now() - this.titleSince > TITLE_WAIT_MICROS) {
            this.started = true;
            RaceProcess.quiet(this.minecraft);
            joinServer(this.minecraft);
        }
    }

    private static void joinServer(Minecraft minecraft) {
        TitleScreen parent = new TitleScreen();
        ServerAddress address = ServerAddress.parseString(SERVER);
        ServerData server = new ServerData("Networked", SERVER, false);

        ConnectScreen.startConnecting(parent, minecraft, address, server, false);
    }

    /** Runs once all steps are done. Goes on to the next scenario only after the server has reported its tick counts. */
    private void leaveScenario() {
        boolean scenarioRan = this.scenarioIndex >= 0;

        if (scenarioRan && !this.ticksAsked) {
            this.ticksAsked = true;
            this.playerTicksPerSecond = 0;
            ask(StageRequest.COUNT_TICKS, 0, false);
            return;
        }

        if (scenarioRan && this.playerTicksPerSecond == 0) {
            return;
        }

        this.scenarioIndex++;

        if (this.scenarioIndex == SCENARIOS.size()) {
            this.finish();
        } else {
            this.prepareScenario();
        }
    }

    private void prepareScenario() {
        Scenario scenario = this.currentScenario();
        this.ready = false;
        this.ticksAsked = false;
        this.addSteps();

        ClientConfig.PREDICT_PICKUPS.set(scenario.networked());
        ask(StageRequest.USE_NETWORKED, 0, scenario.networked());
        ask(StageRequest.PREPARE, scenario.lag(), scenario.spread());
    }

    private Scenario currentScenario() {
        return SCENARIOS.get(this.scenarioIndex);
    }

    private static void ask(int kind, int value, boolean flag) {
        EchoPayload.sendToServer(new StageRequest(kind, value, flag));
    }

    /** Client thread. */
    void onReport(StageReport report) {
        switch (report.kind()) {
            case StageReport.READY -> {
                this.pigId = (int) report.value();
                this.ready = true;
                this.resumeAt = RaceProcess.now() + SCENE_SETTLE_MICROS;
            }
            case StageReport.PLACED_AT -> this.placedAt = (long) report.value();
            case StageReport.ARROW_SPEED -> this.arrowSpeed = report.value();
            case StageReport.COOLDOWN_MILLIS -> this.cooldownMillis = report.value();
            case StageReport.PLAYER_TICKS_PER_SECOND -> {
                this.playerTicksPerSecond = report.value();
                this.record(TIMER, report.value());
            }
            case StageReport.SERVER_TPS -> this.record(SERVER_TPS, report.value());
            default -> {}
        }
    }

    @SubscribeEvent
    public void onFrame(TickEvent.RenderTickEvent event) {
        if (event.phase != TickEvent.Phase.START) {
            return;
        }

        if (this.nextStep != null && this.minecraft.player != null && RaceProcess.now() >= this.startAt) {
            this.currentStep = this.nextStep;
            this.nextStep = null;
            this.stepStartedAt = RaceProcess.now();
            this.currentStep.start().run();
        }

        if (this.currentStep == null || this.minecraft.player == null) {
            return;
        }

        boolean done = this.currentStep.done().getAsBoolean();

        if (!done && this.elapsedMillis() < STEP_LIMIT_MILLIS) {
            return;
        }

        if (done) {
            this.record(this.currentStep.name(), this.currentStep.result().getAsDouble());
        } else {
            this.fail(this.currentStep.name() + " never finished in " + this.currentScenario().name());
        }

        this.currentStep.after().run();
        this.currentStep = null;
        this.resumeAt = RaceProcess.now() + ThreadLocalRandom.current().nextInt(MIN_PAUSE_MICROS, MAX_PAUSE_MICROS);
    }

    private double elapsedMillis() {
        return toMillis(RaceProcess.now() - this.stepStartedAt);
    }

    private static double toMillis(long micros) {
        return micros / 1_000.0;
    }

    private void addSteps() {
        for (int i = 0; i < REPEATS; i++) {
            this.addChest();
            this.addLever();
            this.addEcho();
            this.addPlacing(FLOOR.south(i));
            this.addPickup();
        }

        this.addMining();
        this.addEating();
        this.addCooldown();
        this.addEffect();
        this.addFighting();
        this.addShooting();
    }

    private void addChest() {
        Runnable start = () -> this.use(EMPTY_SLOT, CHEST);
        BooleanSupplier done = () -> this.minecraft.screen instanceof ContainerScreen;
        Runnable after = () -> this.minecraft.player.closeContainer();

        this.steps.add(new Step(CHEST_OPENS, start, done, this::elapsedMillis, after));
    }

    private void addLever() {
        boolean[] poweredBefore = new boolean[1];
        BooleanSupplier powered = () -> this.minecraft.level.getBlockState(LEVER).getValue(LeverBlock.POWERED);

        Runnable start = () -> {
            poweredBefore[0] = powered.getAsBoolean();
            this.use(EMPTY_SLOT, LEVER);
        };
        BooleanSupplier done = () -> powered.getAsBoolean() != poweredBefore[0];

        this.steps.add(new Step(LEVER_FLIPS, start, done, this::elapsedMillis, NOTHING));
    }

    private void addEcho() {
        Runnable start = () -> {
            EchoPayload.answered = false;
            EchoPayload.sendToServer(EchoPayload.INSTANCE);
        };
        BooleanSupplier done = () -> EchoPayload.answered;

        this.steps.add(new Step(MOD_ANSWERS, start, done, this::elapsedMillis, NOTHING));
    }

    /** The client shows the block at once in vanilla too. It must not disappear again when the answers arrive early. */
    private void addPlacing(BlockPos floor) {
        Runnable start = () -> {
            this.placedAt = 0;
            this.use(DIRT_SLOT, floor);
        };
        BooleanSupplier done = () -> {
            if (this.minecraft.level.getBlockState(floor.above()).isAir()) {
                this.fail("a placed block disappeared");
                return true;
            }

            return this.placedAt != 0 && RaceProcess.now() - this.placedAt > PLACED_BLOCK_WATCH_MICROS;
        };
        DoubleSupplier result = () -> toMillis(this.placedAt - this.stepStartedAt);

        this.steps.add(new Step(BLOCK_PLACED, start, done, result, NOTHING));
    }

    private void addPickup() {
        int[] diamondsBefore = new int[1];

        Runnable start = () -> {
            diamondsBefore[0] = this.countDiamonds();
            this.itemSeenAt = 0;
            ask(StageRequest.DROP_ITEM, 0, false);
        };
        BooleanSupplier done = () -> this.itemSeenAt != 0 && this.countDiamonds() > diamondsBefore[0];
        DoubleSupplier result = () -> toMillis(RaceProcess.now() - this.itemSeenAt);

        this.steps.add(new Step(ITEM_TAKEN, start, done, result, NOTHING));
    }

    private int countDiamonds() {
        return this.minecraft.player.getInventory().countItem(Items.DIAMOND);
    }

    @SubscribeEvent
    public void onItemAppears(EntityJoinLevelEvent event) {
        if (event.getLevel().isClientSide() && event.getEntity() instanceof ItemEntity) {
            this.itemSeenAt = RaceProcess.now();
        }
    }

    /** Like {@link ClientMiningTest}: whatever comes back is mined again. */
    private void addMining() {
        Runnable start = () -> {
            this.minecraft.player.getInventory().selected = EMPTY_SLOT;
            this.dirtGone = new boolean[DIRT.size()];
            this.allGoneSince = 0;
            this.reappeared = 0;
            this.miningTick = -1;
        };
        DoubleSupplier result = () -> toMillis(this.allGoneSince - this.stepStartedAt);
        Runnable after = () -> this.record(REAPPEARED, this.reappeared);

        this.steps.add(new Step(DIRT_MINED, start, this::mineDirt, result, after));
    }

    /** Digs at most once per tick, although it is called every frame. Returns whether all dirt has stayed away for long enough. */
    private boolean mineDirt() {
        BlockPos target = this.findDirt();

        if (target == null) {
            if (this.allGoneSince == 0) {
                this.allGoneSince = RaceProcess.now();
            }

            return RaceProcess.now() - this.allGoneSince > DIRT_WATCH_MICROS;
        }

        this.allGoneSince = 0;

        if (this.miningTick != this.minecraft.player.tickCount) {
            this.miningTick = this.minecraft.player.tickCount;
            this.minecraft.gameMode.continueDestroyBlock(target, Direction.UP);
        }

        return false;
    }

    /** Returns the first dirt block that is still there, or null. Also counts the ones that came back. */
    private BlockPos findDirt() {
        BlockPos first = null;

        for (int i = 0; i < DIRT.size(); i++) {
            BlockPos position = DIRT.get(i);
            boolean gone = this.minecraft.level.getBlockState(position).isAir();

            if (this.dirtGone[i] && !gone) {
                this.reappeared++;
            }

            this.dirtGone[i] = gone;

            if (first == null && !gone) {
                first = position;
            }
        }

        return first;
    }

    private void addEating() {
        Runnable start = () -> this.startUsing(APPLE_SLOT);
        // The stage hands out 8 apples.
        BooleanSupplier done = () -> this.minecraft.player.getInventory().getItem(APPLE_SLOT).getCount() < 8;
        Runnable after = () -> this.minecraft.gameMode.releaseUsingItem(this.minecraft.player);

        this.steps.add(new Step(APPLE_EATEN, start, done, this::elapsedMillis, after));
    }

    /** Must not run faster than normal either, which happens if another mod speeds up the same timer. */
    private void addCooldown() {
        Runnable start = () -> {
            this.cooldownMillis = 0;
            // Straight down, so that the pearl brings us back here.
            this.minecraft.player.setXRot(90);
            this.startUsing(PEARL_SLOT);
        };
        BooleanSupplier done = () -> this.cooldownMillis != 0;

        this.steps.add(new Step(COOLDOWN, start, done, () -> this.cooldownMillis, NOTHING));
    }

    /** Must not run faster than normal either, like the cooldown. */
    private void addEffect() {
        long[] seenAt = new long[1];

        Runnable start = () -> {
            seenAt[0] = 0;
            ask(StageRequest.GIVE_EFFECT, 0, false);
        };
        BooleanSupplier done = () -> {
            boolean glowing = this.minecraft.player.hasEffect(MobEffects.GLOWING);

            if (glowing && seenAt[0] == 0) {
                seenAt[0] = RaceProcess.now();
            }

            return !glowing && seenAt[0] != 0;
        };
        DoubleSupplier result = () -> toMillis(RaceProcess.now() - seenAt[0]);

        this.steps.add(new Step(EFFECT, start, done, result, NOTHING));
    }

    /** Two steps: the first hit shows when the pig flinches, and the second step adds the other hits and takes the total. */
    private void addFighting() {
        Runnable startFight = () -> {
            this.healthBefore = this.pig().getHealth();
            this.hits = 0;
            this.minecraft.player.getInventory().selected = SWORD_SLOT;
            this.hit();
        };
        BooleanSupplier flinched = () -> this.pig().hurtTime > 0;

        this.steps.add(new Step(MOB_FLINCHES, startFight, flinched, this::elapsedMillis, NOTHING));

        BooleanSupplier allHitsLanded = () -> {
            if (this.hits < HITS && RaceProcess.now() >= this.nextHitAt) {
                this.hit();
            }

            return this.hits == HITS && RaceProcess.now() >= this.nextHitAt + LAST_HIT_EXTRA_MICROS;
        };
        DoubleSupplier damage = () -> this.healthBefore - this.pig().getHealth();

        this.steps.add(new Step(DAMAGE, NOTHING, allHitsLanded, damage, NOTHING));
    }

    private void addShooting() {
        Runnable start = () -> {
            this.arrowSpeed = 0;
            this.bowReleased = false;
            this.startUsing(BOW_SLOT);
        };
        BooleanSupplier done = () -> {
            if (!this.bowReleased && this.elapsedMillis() > BOW_DRAW_MILLIS) {
                this.bowReleased = true;
                this.minecraft.gameMode.releaseUsingItem(this.minecraft.player);
            }

            return this.arrowSpeed > 0;
        };

        this.steps.add(new Step(ARROW_SPEED, start, done, () -> this.arrowSpeed, NOTHING));
    }

    private LivingEntity pig() {
        return (LivingEntity) this.minecraft.level.getEntity(this.pigId);
    }

    private void hit() {
        this.hits++;
        this.nextHitAt = RaceProcess.now() + HIT_INTERVAL_MICROS;
        this.minecraft.gameMode.attack(this.minecraft.player, this.pig());
    }

    private void use(int slot, BlockPos position) {
        this.minecraft.player.getInventory().selected = slot;

        Vec3 top = Vec3.atBottomCenterOf(position.above());
        BlockHitResult target = new BlockHitResult(top, Direction.UP, position, false);
        this.minecraft.gameMode.useItemOn(this.minecraft.player, InteractionHand.MAIN_HAND, target);
    }

    private void startUsing(int slot) {
        this.minecraft.player.getInventory().selected = slot;
        this.minecraft.gameMode.useItem(this.minecraft.player, InteractionHand.MAIN_HAND);
    }

    private void record(String name, double value) {
        String scenario = this.currentScenario().name();
        double rounded = Math.round(value * 10) / 10.0;
        RaceProcess.LOGGER.info("NETWORKED_ACTION {}: {} = {}", scenario, name, rounded);

        Map<String, List<Double>> byScenario = this.results.computeIfAbsent(name, key -> new HashMap<>());
        byScenario.computeIfAbsent(scenario, key -> new ArrayList<>()).add(value);
    }

    private double median(String name, String scenario) {
        Map<String, List<Double>> byScenario = this.results.getOrDefault(name, Map.of());
        List<Double> values = byScenario.getOrDefault(scenario, List.of()).stream().sorted().toList();

        if (values.isEmpty()) {
            return Double.NaN;
        }

        int middle = values.size() / 2;

        if (values.size() % 2 == 1) {
            return values.get(middle);
        }

        return (values.get(middle - 1) + values.get(middle)) / 2;
    }

    private void fail(String reason) {
        this.failures++;
        RaceProcess.LOGGER.error("NETWORKED_ACTION FAIL: {}", reason);
    }

    private void check(boolean good, String name) {
        if (!good) {
            this.fail(name + " is not good enough");
        }
    }

    private void checkRange(String name, String scenario, double from, double to) {
        double value = this.median(name, scenario);
        this.check(value >= from && value <= to, name + ", " + scenario);
    }

    private void checkAll() {
        this.checkMining();

        // How slow a real server gets is for people to judge.
        if (SERVER.isEmpty()) {
            this.checkResponses();
            this.checkTimers();
        }
    }

    private void checkMining() {
        for (Scenario scenario : SCENARIOS) {
            if (scenario.networked()) {
                this.check(this.median(REAPPEARED, scenario.name()) == 0, REAPPEARED + ", " + scenario.name());
                this.checkRange(DIRT_MINED, scenario.name(), 2_500, 3_400);
            }
        }
    }

    private void checkResponses() {
        for (String name : List.of(CHEST_OPENS, LEVER_FLIPS, MOD_ANSWERS, BLOCK_PLACED, MOB_FLINCHES)) {
            // Vanilla takes about 100 when busy.
            this.check(this.median(name, BUSY_NETWORKED) < 40, name + " when busy");
            this.check(this.median(name, NO_LAG_NETWORKED) < 60, name + " without lag");
        }
    }

    /** Too fast is as wrong as too slow. */
    private void checkTimers() {
        for (String scenario : List.of(BUSY_NETWORKED, FROZEN_NETWORKED)) {
            this.checkRange(APPLE_EATEN, scenario, 1_450, 2_100);
            this.checkRange(COOLDOWN, scenario, 850, 1_500);
            this.checkRange(EFFECT, scenario, 1_800, 2_600);
            this.checkRange(DAMAGE, scenario, 18, 20.5);
            this.checkRange(ARROW_SPEED, scenario, 2.8, 3.2);
        }

        for (Scenario scenario : SCENARIOS) {
            if (scenario.networked()) {
                double rate = this.median(TIMER, scenario.name());
                this.check(rate > 18.5 && rate < 20.8, TIMER + ", " + scenario.name());
            }
        }
    }

    private void finish() {
        this.finished = true;
        ask(StageRequest.USE_NETWORKED, 0, true);
        this.checkAll();
        this.logSummary();

        RaceProcess.stop(this.minecraft, this.failures > 0);
    }

    /** Logs a table with one row per measured thing and one column per scenario. */
    private void logSummary() {
        StringBuilder header = new StringBuilder(String.format("%-32s", "median (worst)"));

        for (Scenario scenario : SCENARIOS) {
            header.append(String.format(" | %-23s", scenario.name()));
        }

        RaceProcess.LOGGER.info("NETWORKED_ACTION SUMMARY {}", header);

        for (String name : this.results.keySet()) {
            StringBuilder row = new StringBuilder(String.format("%-32s", name));

            for (Scenario scenario : SCENARIOS) {
                row.append(String.format(" | %23s", this.formatResult(name, scenario.name())));
            }

            RaceProcess.LOGGER.info("NETWORKED_ACTION SUMMARY {}", row);
        }

        String verdict = this.failures == 0 ? "PASS" : "FAIL: " + this.failures + " problems";
        RaceProcess.LOGGER.info("NETWORKED_ACTION SUMMARY {}", verdict);
    }

    private String formatResult(String name, String scenario) {
        List<Double> values = this.results.get(name).getOrDefault(scenario, List.of());

        if (values.isEmpty()) {
            return "-";
        }

        if (values.size() == 1) {
            return String.format("%.1f", values.get(0));
        }

        return String.format("%.0f (%.0f)", this.median(name, scenario), Collections.max(values));
    }

    private static void createWorld(Minecraft minecraft) {
        GameRules rules = new GameRules();
        rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, null);

        LevelSettings settings = new LevelSettings(
                "Networked actions",
                GameType.SURVIVAL,
                false,
                Difficulty.PEACEFUL,
                true,
                rules,
                WorldDataConfiguration.DEFAULT);

        minecraft.createWorldOpenFlows().createFreshLevel(
                "actions-" + System.currentTimeMillis(),
                settings,
                new WorldOptions(0L, false, false),
                registries -> registries.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).createWorldDimensions());
    }
}
