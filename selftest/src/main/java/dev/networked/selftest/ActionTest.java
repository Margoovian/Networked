package dev.networked.selftest;

import static dev.networked.selftest.ActionStage.*;

import dev.networked.client.ClientConfig;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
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
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * Does many unrelated things in a real client on a slow server. Nothing in Networked knows about any of them, so this shows
 * whether it works in general.
 */
final class ActionTest {
    /** The address of a dedicated server, or empty to test in singleplayer. */
    private static final String SERVER = System.getProperty("networked.stage.server", "");
    private static final int REPEATS = PLACES;
    private static final int STEP_LIMIT_MILLIS = 25_000;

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

    /** @param spread whether the lag comes from many slow entities, or in one piece that nothing can interrupt */
    private record Scenario(String name, boolean networked, int lag, boolean spread) {}

    /** On a dedicated server the lag is real, so both ways are measured twice in turn. */
    private static final List<Scenario> SCENARIOS = !SERVER.isEmpty() ? List.of(
            new Scenario("Networked off", false, 0, false),
            new Scenario("Networked on", true, 0, false),
            new Scenario("Networked off, again", false, 0, false),
            new Scenario("Networked on, again", true, 0, false)) : List.of(
            new Scenario("no lag, vanilla", false, 0, false),
            new Scenario("no lag, Networked", true, 0, false),
            new Scenario("busy 5 TPS, vanilla", false, 200, true),
            new Scenario("busy 5 TPS, Networked", true, 200, true),
            new Scenario("frozen 5 TPS, vanilla", false, 200, false),
            new Scenario("frozen 5 TPS, Networked", true, 200, false));

    /** One thing to do. {@code done} is checked before every frame, and {@code result} is what gets recorded. */
    private record Step(String name, Runnable start, BooleanSupplier done, DoubleSupplier result, Runnable after) {}

    private final Minecraft minecraft = Minecraft.getInstance();
    private final Map<String, Map<String, List<Double>>> results = new LinkedHashMap<>();
    private final Queue<Step> steps = new ArrayDeque<>();
    private Step next;
    private long startAt;
    private Step current;
    private boolean started;
    private boolean finished;
    private int scenario = -1;
    private long resumeAt;
    private long stepStartedAt;
    private boolean ticksAsked;
    private long titleSince;
    private int failures;

    // For the step that is running
    private int hits;
    private long nextHitAt;
    private float healthBefore;
    private boolean released;

    private int comeBack;
    private int miningTick;
    private long itemSeenAt;

    // Told by the server
    private boolean ready;
    private int pigId;
    private long placedAt;
    private double arrowSpeed;
    private double cooldown;
    private double playerTicks;

    ActionTest() {
        RaceProcess.startWatchdog();
    }

    @SubscribeEvent
    void onClientTick(ClientTickEvent.Post event) {
        if (!this.started) {
            if (SERVER.isEmpty() && RaceProcess.atTitle(this.minecraft)) {
                this.started = true;
                RaceProcess.quiet(this.minecraft);
                createWorld(this.minecraft);
            } else if (!SERVER.isEmpty() && this.minecraft.getOverlay() == null && this.minecraft.screen != null) {
                // Other mods may show their own screens first.
                this.titleSince = this.titleSince == 0 ? RaceProcess.now() : this.titleSince;
                if (RaceProcess.now() - this.titleSince > 3_000_000) {
                    this.started = true;
                    RaceProcess.quiet(this.minecraft);
                    ConnectScreen.startConnecting(new TitleScreen(), this.minecraft, ServerAddress.parseString(SERVER),
                            new ServerData("Networked", SERVER, ServerData.Type.OTHER), false, null);
                }
            }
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
        if (this.minecraft.screen == null) {
            this.minecraft.setScreen(new ChatScreen("")); // Keeps the real mouse out.
        }
        long now = RaceProcess.now();
        if (this.current != null || this.next != null || now < this.resumeAt || this.scenario >= 0 && !this.ready) {
            return;
        }
        if (this.steps.isEmpty()) {
            if (this.scenario >= 0 && !this.ticksAsked) {
                this.ticksAsked = true;
                this.playerTicks = 0;
                ask(StageRequest.COUNT_TICKS, 0, false);
                return;
            }
            if (this.scenario >= 0 && this.playerTicks == 0) {
                return;
            }
            if (++this.scenario == SCENARIOS.size()) {
                this.finish();
            } else {
                this.prepare(now);
            }
            return;
        }
        this.next = this.steps.remove();
        // Client and server tick in step in singleplayer, so start at a random moment instead of on a tick.
        this.startAt = now + ThreadLocalRandom.current().nextInt(50_000);
    }

    @SubscribeEvent
    void onFrame(RenderFrameEvent.Pre event) {
        if (this.next != null && this.minecraft.player != null && RaceProcess.now() >= this.startAt) {
            this.current = this.next;
            this.next = null;
            this.stepStartedAt = RaceProcess.now();
            this.current.start().run();
        }
        if (this.current == null || this.minecraft.player == null) {
            return;
        }
        boolean done = this.current.done().getAsBoolean();
        if (!done && this.elapsed() < STEP_LIMIT_MILLIS) {
            return;
        }
        if (done) {
            this.record(this.current.name(), this.current.result().getAsDouble());
        } else {
            this.fail(this.current.name() + " never finished in " + SCENARIOS.get(this.scenario).name());
        }
        this.current.after().run();
        this.current = null;
        // A random part of exactly one slow tick, so that the steps are spread evenly over it.
        this.resumeAt = RaceProcess.now() + ThreadLocalRandom.current().nextInt(50_000, 250_000);
    }

    private static void ask(int kind, int value, boolean flag) {
        PacketDistributor.sendToServer(new StageRequest(kind, value, flag));
    }

    /** Client thread. */
    void onReport(StageReport report) {
        switch (report.kind()) {
            case StageReport.READY -> {
                this.pigId = (int) report.value();
                this.ready = true;
                this.resumeAt = RaceProcess.now() + 1_500_000;
            }
            case StageReport.PLACED_AT -> this.placedAt = (long) report.value();
            case StageReport.ARROW_SPEED -> this.arrowSpeed = report.value();
            case StageReport.COOLDOWN_MILLIS -> this.cooldown = report.value();
            case StageReport.PLAYER_TICKS_PER_SECOND -> {
                this.playerTicks = report.value();
                this.record(TIMER, report.value());
            }
            case StageReport.SERVER_TPS -> this.record(SERVER_TPS, report.value());
            default -> {}
        }
    }

    private double elapsed() {
        return (RaceProcess.now() - this.stepStartedAt) / 1_000.0;
    }

    private void addSteps() {
        for (int i = 0; i < REPEATS; i++) {
            this.steps.add(new Step(CHEST_OPENS, () -> this.use(EMPTY_SLOT, CHEST),
                    () -> this.minecraft.screen instanceof ContainerScreen, this::elapsed, () -> this.minecraft.player.closeContainer()));
            this.addLever();
            this.steps.add(new Step(MOD_ANSWERS, () -> {
                EchoPayload.answered = false;
                PacketDistributor.sendToServer(EchoPayload.INSTANCE);
            }, () -> EchoPayload.answered, this::elapsed, () -> {}));
            this.addPlacing(FLOOR.south(i));
            this.addPickup();
        }
        this.addMining();
        this.addEating();
        this.addWaiting();
        this.addFighting();
        this.addShooting();
    }

    private void addLever() {
        boolean[] before = new boolean[1];
        BooleanSupplier on = () -> this.minecraft.level.getBlockState(LEVER).getValue(LeverBlock.POWERED);
        this.steps.add(new Step(LEVER_FLIPS, () -> {
            before[0] = on.getAsBoolean();
            this.use(EMPTY_SLOT, LEVER);
        }, () -> on.getAsBoolean() != before[0], this::elapsed, () -> {}));
    }

    /** The client shows the block at once in vanilla too. It must not disappear again when the answers arrive early. */
    private void addPlacing(BlockPos floor) {
        this.steps.add(new Step(BLOCK_PLACED, () -> {
            this.placedAt = 0;
            this.use(DIRT_SLOT, floor);
        }, () -> {
            if (this.minecraft.level.getBlockState(floor.above()).isAir()) {
                this.fail("a placed block disappeared");
                return true;
            }
            return this.placedAt != 0 && RaceProcess.now() - this.placedAt > 300_000;
        }, () -> (this.placedAt - this.stepStartedAt) / 1_000.0, () -> {}));
    }

    private void addPickup() {
        int[] before = new int[1];
        this.steps.add(new Step(ITEM_TAKEN, () -> {
            before[0] = this.minecraft.player.getInventory().countItem(Items.DIAMOND);
            this.itemSeenAt = 0;
            ask(StageRequest.DROP_ITEM, 0, false);
        }, () -> this.itemSeenAt != 0 && this.minecraft.player.getInventory().countItem(Items.DIAMOND) > before[0],
                () -> (RaceProcess.now() - this.itemSeenAt) / 1_000.0, () -> {}));
    }

    @SubscribeEvent
    void onItemAppears(EntityJoinLevelEvent event) {
        if (event.getLevel().isClientSide() && event.getEntity() instanceof ItemEntity) {
            this.itemSeenAt = RaceProcess.now();
        }
    }

    /** Like {@link ClientMiningTest}: whatever comes back is mined again. */
    private void addMining() {
        boolean[] gone = new boolean[DIRT.size()];
        long[] clearSince = new long[1];
        this.steps.add(new Step(DIRT_MINED, () -> {
            this.minecraft.player.getInventory().selected = EMPTY_SLOT;
            Arrays.fill(gone, false);
            clearSince[0] = 0;
            this.comeBack = 0;
            this.miningTick = -1;
        }, () -> {
            BlockPos target = null;
            for (int i = 0; i < DIRT.size(); i++) {
                boolean air = this.minecraft.level.getBlockState(DIRT.get(i)).isAir();
                this.comeBack += gone[i] && !air ? 1 : 0;
                gone[i] = air;
                target = target == null && !air ? DIRT.get(i) : target;
            }
            if (target == null) {
                clearSince[0] = clearSince[0] == 0 ? RaceProcess.now() : clearSince[0];
                return RaceProcess.now() - clearSince[0] > 1_500_000;
            }
            clearSince[0] = 0;
            if (this.miningTick != this.minecraft.player.tickCount) {
                this.miningTick = this.minecraft.player.tickCount;
                this.minecraft.gameMode.continueDestroyBlock(target, Direction.UP);
            }
            return false;
        }, () -> (clearSince[0] - this.stepStartedAt) / 1_000.0, () -> this.record(REAPPEARED, this.comeBack)));
    }

    private void addEating() {
        this.steps.add(new Step(APPLE_EATEN, () -> this.startUsing(APPLE_SLOT),
                () -> this.minecraft.player.getInventory().getItem(APPLE_SLOT).getCount() < 8, this::elapsed,
                () -> this.minecraft.gameMode.releaseUsingItem(this.minecraft.player)));
    }

    /** Neither must run faster than normal either, which happens if another mod speeds up the same timer. */
    private void addWaiting() {
        this.steps.add(new Step(COOLDOWN, () -> {
            this.cooldown = 0;
            this.minecraft.player.setXRot(90); // Straight down, so that the pearl brings us back here.
            this.startUsing(PEARL_SLOT);
        }, () -> this.cooldown != 0, () -> this.cooldown, () -> {}));
        long[] seenAt = new long[1];
        this.steps.add(new Step(EFFECT, () -> {
            seenAt[0] = 0;
            ask(StageRequest.GIVE_EFFECT, 0, false);
        }, () -> {
            boolean glowing = this.minecraft.player.hasEffect(MobEffects.GLOWING);
            if (glowing && seenAt[0] == 0) {
                seenAt[0] = RaceProcess.now();
            }
            return !glowing && seenAt[0] != 0;
        }, () -> (RaceProcess.now() - seenAt[0]) / 1_000.0, () -> {}));
    }

    private void addFighting() {
        this.steps.add(new Step(MOB_FLINCHES, () -> {
            this.healthBefore = this.pig().getHealth();
            this.hits = 0;
            this.minecraft.player.getInventory().selected = SWORD_SLOT;
            this.hit();
        }, () -> this.pig().hurtTime > 0, this::elapsed, () -> {}));
        // An iron sword is ready again after 0.625 s, and a mob can be hurt again after 0.5 s.
        this.steps.add(new Step(DAMAGE, () -> {}, () -> {
            if (this.hits < 4 && RaceProcess.now() >= this.nextHitAt) {
                this.hit();
            }
            return this.hits == 4 && RaceProcess.now() >= this.nextHitAt + 200_000;
        }, () -> this.healthBefore - this.pig().getHealth(), () -> {}));
    }

    private void addShooting() {
        this.steps.add(new Step(ARROW_SPEED, () -> {
            this.arrowSpeed = 0;
            this.released = false;
            this.startUsing(BOW_SLOT);
        }, () -> {
            if (!this.released && this.elapsed() > 1_100) {
                this.released = true;
                this.minecraft.gameMode.releaseUsingItem(this.minecraft.player);
            }
            return this.arrowSpeed > 0;
        }, () -> this.arrowSpeed, () -> {}));
    }

    private LivingEntity pig() {
        return (LivingEntity) this.minecraft.level.getEntity(this.pigId);
    }

    private void hit() {
        this.hits++;
        this.nextHitAt = RaceProcess.now() + 750_000;
        this.minecraft.gameMode.attack(this.minecraft.player, this.pig());
    }

    private void use(int slot, BlockPos pos) {
        this.minecraft.player.getInventory().selected = slot;
        Vec3 top = Vec3.atBottomCenterOf(pos.above());
        this.minecraft.gameMode.useItemOn(this.minecraft.player, InteractionHand.MAIN_HAND, new BlockHitResult(top, Direction.UP, pos, false));
    }

    private void startUsing(int slot) {
        this.minecraft.player.getInventory().selected = slot;
        this.minecraft.gameMode.useItem(this.minecraft.player, InteractionHand.MAIN_HAND);
    }

    private void prepare(long now) {
        Scenario next = SCENARIOS.get(this.scenario);
        this.ready = false;
        this.ticksAsked = false;
        this.addSteps();
        ClientConfig.PREDICT_PICKUPS.set(next.networked());
        ask(StageRequest.USE_NETWORKED, 0, next.networked());
        ask(StageRequest.PREPARE, next.lag(), next.spread());
    }

    private void record(String name, double value) {
        RaceProcess.LOGGER.info("NETWORKED_ACTION {}: {} = {}", SCENARIOS.get(this.scenario).name(), name, Math.round(value * 10) / 10.0);
        this.results.computeIfAbsent(name, key -> new HashMap<>())
                .computeIfAbsent(SCENARIOS.get(this.scenario).name(), key -> new ArrayList<>()).add(value);
    }

    private double median(String name, String scenario) {
        List<Double> values = this.results.getOrDefault(name, Map.of()).getOrDefault(scenario, List.of()).stream().sorted().toList();
        int middle = values.size() / 2;
        return values.isEmpty() ? Double.NaN : values.size() % 2 == 1 ? values.get(middle) : (values.get(middle - 1) + values.get(middle)) / 2;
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
        for (Scenario scenario : SCENARIOS) {
            if (scenario.networked()) {
                this.check(this.median(REAPPEARED, scenario.name()) == 0, REAPPEARED + ", " + scenario.name());
                this.checkRange(DIRT_MINED, scenario.name(), 2_500, 3_400);
            }
        }
        if (!SERVER.isEmpty()) {
            return; // How slow a real server gets is for people to judge.
        }
        for (String name : List.of(CHEST_OPENS, LEVER_FLIPS, MOD_ANSWERS, BLOCK_PLACED, MOB_FLINCHES)) {
            this.check(this.median(name, "busy 5 TPS, Networked") < 40, name + " when busy"); // Vanilla takes about 100.
            this.check(this.median(name, "no lag, Networked") < 60, name + " without lag");
        }
        for (String scenario : List.of("busy 5 TPS, Networked", "frozen 5 TPS, Networked")) {
            // Too fast is as wrong as too slow.
            this.checkRange(APPLE_EATEN, scenario, 1_450, 2_100);
            this.checkRange(COOLDOWN, scenario, 850, 1_500);
            this.checkRange(EFFECT, scenario, 1_800, 2_600);
            this.checkRange(DAMAGE, scenario, 18, 20.5);
            this.checkRange(ARROW_SPEED, scenario, 2.8, 3.2);
        }
        for (Scenario scenario : SCENARIOS) {
            double rate = this.median(TIMER, scenario.name());
            this.check(!scenario.networked() || rate > 18.5 && rate < 20.8, TIMER + ", " + scenario.name());
        }
    }

    private void finish() {
        this.finished = true;
        ask(StageRequest.USE_NETWORKED, 0, true);
        this.checkAll();
        StringBuilder header = new StringBuilder(String.format("%-32s", "median (worst)"));
        SCENARIOS.forEach(scenario -> header.append(String.format(" | %-23s", scenario.name())));
        RaceProcess.LOGGER.info("NETWORKED_ACTION SUMMARY {}", header);
        this.results.forEach((name, byScenario) -> {
            StringBuilder line = new StringBuilder(String.format("%-32s", name));
            for (Scenario scenario : SCENARIOS) {
                List<Double> values = byScenario.getOrDefault(scenario.name(), List.of());
                line.append(String.format(" | %23s", values.isEmpty() ? "-" : values.size() == 1 ? String.format("%.1f", values.getFirst())
                        : String.format("%.0f (%.0f)", this.median(name, scenario.name()), Collections.max(values))));
            }
            RaceProcess.LOGGER.info("NETWORKED_ACTION SUMMARY {}", line);
        });
        RaceProcess.LOGGER.info("NETWORKED_ACTION SUMMARY {}", this.failures == 0 ? "PASS" : "FAIL: " + this.failures + " problems");
        RaceProcess.stop(this.minecraft, this.failures > 0);
    }

    private static void createWorld(Minecraft minecraft) {
        GameRules rules = new GameRules();
        rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, null);
        LevelSettings settings = new LevelSettings("Networked actions", GameType.SURVIVAL, false, Difficulty.PEACEFUL, true, rules, WorldDataConfiguration.DEFAULT);
        minecraft.createWorldOpenFlows().createFreshLevel(
                "actions-" + System.currentTimeMillis(), settings, new WorldOptions(0L, false, false),
                registries -> registries.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).createWorldDimensions(),
                minecraft.screen);
    }
}
