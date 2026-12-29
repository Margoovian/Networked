package dev.networked.selftest;

import dev.networked.server.dev.LagSimulator;
import java.io.IOException;
import java.net.InetAddress;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import net.minecraft.client.Minecraft;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.common.util.TriState;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.entity.player.ItemEntityPickupEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** The first player, whose game also runs the server. Drops the items, judges every round and prints the results. */
final class RaceHost {
    private static final int GUEST_JOIN_LIMIT_MILLIS = 100_000;
    private static final int RUN_LIMIT_MILLIS = 200_000;
    private static final int ROUND_LIMIT_MILLIS = 8_000;
    private static final int LOADING_MILLIS = 2_000;
    private static final int Y = -60;
    private static final double Z = 0.5;

    /**
     * Without {@code contested}, only the guest is near the item, which lies there for a while before they step to it.
     *
     * @param refused the server never hands the item over, so whatever the guest was shown has to be taken back
     */
    private record Scenario(String name, boolean networked, int tickLag, int hostPing, int guestPing, boolean contested, int rounds, boolean refused) {
        Scenario(String name, boolean networked, int tickLag, int hostPing, int guestPing, boolean contested, int rounds) {
            this(name, networked, tickLag, hostPing, guestPing, contested, rounds, false);
        }
    }

    /** The host gets the higher ping: vanilla favours the player who joined first, and Networked the claim that arrives first. */
    private static final List<Scenario> SCENARIOS = List.of(
            new Scenario("warm-up, ignore", false, 0, 0, 0, true, 3),
            new Scenario("no lag, vanilla", false, 0, 0, 0, true, 6),
            new Scenario("no lag, Networked", true, 0, 0, 0, true, 6),
            new Scenario("5 TPS, vanilla", false, 200, 0, 0, true, 6),
            new Scenario("5 TPS, Networked", true, 200, 0, 0, true, 6),
            new Scenario("5 TPS + 80/60ms ping, vanilla", false, 200, 80, 60, true, 6),
            new Scenario("5 TPS + 80/60ms ping, Networked", true, 200, 80, 60, true, 6),
            new Scenario("alone, 5 TPS + 60ms, vanilla", false, 200, 80, 60, false, 5),
            new Scenario("alone, 5 TPS + 60ms, Networked", true, 200, 80, 60, false, 5),
            new Scenario("refused, 5 TPS + 60ms, Networked", true, 200, 80, 60, false, 3, true));

    private enum Phase { WAITING_FOR_GUEST, READY, DROPPING, RACING, FINISHED }

    // Client thread
    private boolean started;
    private boolean worldRequested;
    private boolean portOpened;

    // Server thread
    private final long startedAt = RaceProcess.now();
    private final List<String> summary = new ArrayList<>();
    private Phase phase = Phase.WAITING_FOR_GUEST;
    private ServerPlayer host;
    private ServerPlayer guest;
    private long guestJoinedAt;
    private int scenarioIndex;
    private int round;
    private int failures;
    private Results results = new Results();
    private final Map<String, Results> finished = new HashMap<>();

    // Server thread, reset each round
    private ItemEntity item;
    private long droppedAt;
    private long takenAt;
    private ServerPlayer takenBy;
    private int pickups;
    private boolean countWasWrong;

    /** Times of one scenario in microseconds, each measured from when that player first touched the item. */
    private static final class Results {
        private final List<Long> serverTook = new ArrayList<>();
        private final List<Long> winnerShown = new ArrayList<>();
        private final List<Long> winnerSettled = new ArrayList<>();
        private final List<Long> loserSettled = new ArrayList<>();
        private int hostWins;
        private int guestWins;
        private int takenBack;
        private int doubled;
    }

    RaceHost() {
        RaceProcess.startWatchdog();
    }

    @SubscribeEvent
    void onClientTick(ClientTickEvent.Post event) {
        Minecraft minecraft = Minecraft.getInstance();
        if (!this.started) {
            this.started = true;
            RaceProcess.quiet(minecraft);
        }
        if (!this.worldRequested && RaceProcess.atTitle(minecraft)) {
            this.worldRequested = true;
            createWorld(minecraft);
        }
        IntegratedServer server = minecraft.getSingleplayerServer();
        if (minecraft.player != null && server != null) {
            RaceProcess.keepChatOpen(minecraft);
            if (!this.portOpened) {
                this.portOpened = true;
                server.execute(() -> openPort(server));
            }
        }
    }

    /**
     * Not {@code publishServer}, because that listens on every network interface. With authentication off, only this
     * machine may connect.
     */
    private static void openPort(IntegratedServer server) {
        try {
            server.setUsesAuthentication(false);
            server.getConnection().startTcpServerListener(InetAddress.getByName(RaceProcess.ADDRESS), RaceProcess.PORT);
            Files.createDirectories(RaceProcess.DIR);
            Files.createFile(RaceProcess.HOST_READY);
        } catch (IOException e) {
            throw new IllegalStateException("Could not open the race server", e);
        }
    }

    @SubscribeEvent
    void onServerTick(ServerTickEvent.Post event) throws IOException {
        MinecraftServer server = event.getServer();
        long now = RaceProcess.now();
        if (this.phase == Phase.FINISHED) {
            return;
        }
        if (this.phase == Phase.WAITING_FOR_GUEST) {
            this.waitForGuest(server, now);
        } else if (server.getPlayerCount() != 2) {
            this.fail("a player left");
            this.finish();
        } else if (now - this.startedAt > RUN_LIMIT_MILLIS * 1_000L) {
            this.fail("the whole run took too long");
            this.finish();
        } else if (this.phase == Phase.READY) {
            this.prepareRound(server);
        } else if (this.phase == Phase.RACING) {
            int total = RaceView.count(this.host.getInventory()) + RaceView.count(this.guest.getInventory())
                    + server.overworld().getEntities(EntityType.ITEM, Entity::isAlive).stream().mapToInt(entity -> entity.getItem().getCount()).sum();
            if (total != 1 && !this.countWasWrong) {
                this.countWasWrong = true;
                this.fail("there are " + total + " items instead of 1");
            }
            if (SCENARIOS.get(this.scenarioIndex).refused() && RaceReport.exists(name(this.guest), this.item.getId())) {
                this.judgeRefusal(RaceReport.receive(name(this.guest), this.item.getId()));
                this.nextRound();
            } else if (RaceReport.exists(name(this.host), this.item.getId()) && RaceReport.exists(name(this.guest), this.item.getId())) {
                this.judge(RaceReport.receive(name(this.host), this.item.getId()), RaceReport.receive(name(this.guest), this.item.getId()));
                this.nextRound();
            } else if (now - this.droppedAt > ROUND_LIMIT_MILLIS * 1_000L) {
                this.fail("the players' views did not settle");
                this.nextRound();
            }
        }
    }

    private void waitForGuest(MinecraftServer server, long now) {
        if (server.getPlayerCount() == 2) {
            if (this.guestJoinedAt == 0) {
                this.guestJoinedAt = now;
            } else if (now - this.guestJoinedAt > LOADING_MILLIS * 1_000L) {
                for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                    if (server.isSingleplayerOwner(player.getGameProfile())) {
                        this.host = player;
                    } else {
                        this.guest = player;
                    }
                }
                this.phase = Phase.READY;
            }
        } else if (now - this.startedAt > GUEST_JOIN_LIMIT_MILLIS * 1_000L) {
            this.fail("the guest did not join");
            this.finish();
        }
    }

    private void prepareRound(MinecraftServer server) throws IOException {
        Scenario scenario = SCENARIOS.get(this.scenarioIndex);
        this.phase = Phase.DROPPING;
        ServerSettings.setAll(scenario.networked());
        if (scenario.networked()) {
            Files.deleteIfExists(RaceProcess.VANILLA_ROUND);
        } else if (!Files.exists(RaceProcess.VANILLA_ROUND)) {
            Files.createFile(RaceProcess.VANILLA_ROUND);
        }
        LagSimulator.setTickLag(scenario.tickLag());
        LagSimulator.setPing(this.host, scenario.hostPing());
        LagSimulator.setPing(this.guest, scenario.guestPing());
        server.overworld().getEntities(EntityType.ITEM, Entity::isAlive).forEach(Entity::discard);
        // The item lands at x = 0.5. A step is 1.5 blocks.
        this.place(this.host, scenario.contested() ? -0.6 : -10);
        this.place(this.guest, scenario.contested() ? 1.6 : -2);
        // Items normally drop at any point between two ticks, so do not start from the tick itself.
        int delay = 200 + ThreadLocalRandom.current().nextInt(100);
        CompletableFuture.delayedExecutor(delay, TimeUnit.MILLISECONDS).execute(() -> server.execute(() -> this.drop(server.overworld())));
    }

    private void place(ServerPlayer player, double x) {
        player.getInventory().clearContent();
        // Send it now, so that the client's inventory is empty before the next item appears.
        player.inventoryMenu.broadcastChanges();
        if (player.position().distanceToSqr(x, Y, Z) > 0.0001) {
            player.teleportTo(x, Y, Z);
        }
    }

    private void drop(ServerLevel level) {
        this.item = new ItemEntity(level, 0.5, Y, Z, new ItemStack(Items.DIAMOND), 0, 0, 0);
        this.item.setNoPickUpDelay();
        this.takenAt = 0;
        this.takenBy = null;
        this.pickups = 0;
        this.countWasWrong = false;
        this.droppedAt = RaceProcess.now();
        level.addFreshEntity(this.item);
        this.phase = Phase.RACING;
    }

    @SubscribeEvent
    void onPickup(ItemEntityPickupEvent.Post event) {
        if (event.getItemEntity() == this.item && event.getPlayer() instanceof ServerPlayer player) {
            this.pickups++;
            this.takenAt = RaceProcess.now();
            this.takenBy = player;
        }
    }

    @SubscribeEvent
    void beforePickup(ItemEntityPickupEvent.Pre event) {
        if (this.phase == Phase.RACING && SCENARIOS.get(this.scenarioIndex).refused()) {
            event.setCanPickup(TriState.FALSE);
        }
    }

    private void judgeRefusal(RaceReport guestReport) {
        if (this.pickups != 0 || guestReport.endCount() != 0) {
            this.fail("a refused item is still shown: guest sees " + guestReport.endCount() + ", " + this.pickups + " pickups");
        } else if (guestReport.shownAt() == 0 || guestReport.takenBack() != 1) {
            this.fail("a refused item should be shown and taken back once, not " + guestReport.takenBack() + " times");
        }
        this.results.takenBack += guestReport.takenBack();
        RaceProcess.LOGGER.info("NETWORKED_RACE ROUND {} #{} | guest {}", SCENARIOS.get(this.scenarioIndex).name(), this.round, this.describe(guestReport));
    }

    private void judge(RaceReport hostReport, RaceReport guestReport) {
        Scenario scenario = SCENARIOS.get(this.scenarioIndex);
        int hostCount = RaceView.count(this.host.getInventory());
        int guestCount = RaceView.count(this.guest.getInventory());
        if (hostCount + guestCount != 1 || this.pickups != 1) {
            this.fail("not exactly one winner: host has " + hostCount + ", guest has " + guestCount + ", " + this.pickups + " pickups");
            return;
        }
        if (hostReport.endCount() != hostCount || guestReport.endCount() != guestCount) {
            this.fail("a player's screen disagrees with the server: host sees " + hostReport.endCount() + " and has " + hostCount
                    + ", guest sees " + guestReport.endCount() + " and has " + guestCount);
            return;
        }
        boolean hostWon = hostCount == 1;
        RaceReport winner = hostWon ? hostReport : guestReport;
        RaceReport loser = hostWon ? guestReport : hostReport;
        if (this.takenBy != (hostWon ? this.host : this.guest) || winner.touchedAt() == 0
                || (scenario.contested() ? loser.touchedAt() == 0 : hostWon || loser.touchedAt() != 0)) {
            this.fail("the round did not go as set up");
            return;
        }
        this.results.serverTook.add(this.takenAt - winner.touchedAt());
        this.results.winnerShown.add(winner.shownAt() - winner.touchedAt());
        this.results.winnerSettled.add(winner.settledAt() - winner.touchedAt());
        if (scenario.contested()) {
            this.results.loserSettled.add(loser.settledAt() - loser.touchedAt());
        }
        this.results.hostWins += hostWon ? 1 : 0;
        this.results.guestWins += hostWon ? 0 : 1;
        this.results.takenBack += hostReport.takenBack() + guestReport.takenBack();
        this.results.doubled += Math.max(hostReport.mostSeen(), guestReport.mostSeen()) > 1 ? 1 : 0;
        RaceProcess.LOGGER.info("NETWORKED_RACE ROUND {} #{} | ms after the drop: taken {} by {} | host {} | guest {}", scenario.name(), this.round,
                this.sinceDrop(this.takenAt), hostWon ? "host" : "guest", this.describe(hostReport), this.describe(guestReport));
    }

    private String describe(RaceReport report) {
        return "touch " + this.sinceDrop(report.touchedAt()) + ", shown " + this.sinceDrop(report.shownAt()) + ", settled " + this.sinceDrop(report.settledAt());
    }

    private String sinceDrop(long time) {
        return time == 0 ? "-" : String.format("%.1f", (time - this.droppedAt) / 1_000.0);
    }

    private void nextRound() {
        this.phase = Phase.READY;
        Scenario scenario = SCENARIOS.get(this.scenarioIndex);
        if (++this.round < scenario.rounds()) {
            return;
        }
        this.summary.add(String.format("%-32s | %4d/%-5d | %14s | %14s | %14s | %14s | %10d | %7d", scenario.name(),
                this.results.hostWins, this.results.guestWins, medianAndWorst(this.results.serverTook), medianAndWorst(this.results.winnerShown),
                medianAndWorst(this.results.winnerSettled), medianAndWorst(this.results.loserSettled), this.results.takenBack, this.results.doubled));
        if (!scenario.refused() && this.results.takenBack + this.results.doubled > 0) {
            this.fail("items were taken back or shown twice");
        }
        this.finished.put(scenario.name(), this.results);
        this.results = new Results();
        this.round = 0;
        if (this.scenarioIndex == SCENARIOS.size() - 1) {
            this.requireFaster("5 TPS", 0.5);
            this.requireFaster("5 TPS + 80/60ms ping", 0.7);
            this.requireFaster("alone, 5 TPS + 60ms", 0.2);
            this.finish();
        } else {
            this.scenarioIndex++;
        }
    }

    /** Otherwise this test would pass even if the mod did nothing. */
    private void requireFaster(String scenario, double share) {
        Results vanilla = this.finished.get(scenario + ", vanilla");
        Results networked = this.finished.get(scenario + ", Networked");
        if (networked.winnerShown.isEmpty() || vanilla.winnerShown.isEmpty() || median(networked.winnerShown) > median(vanilla.winnerShown) * share) {
            this.fail("Networked is not clearly faster than vanilla: " + scenario);
        }
    }

    private static double median(List<Long> micros) {
        List<Long> sorted = micros.stream().sorted().toList();
        int middle = sorted.size() / 2;
        return sorted.size() % 2 == 1 ? sorted.get(middle) : (sorted.get(middle - 1) + sorted.get(middle)) / 2.0;
    }

    private static String medianAndWorst(List<Long> micros) {
        if (micros.isEmpty()) {
            return "-";
        }
        return String.format("%.0f / %.0f", median(micros) / 1_000, Collections.max(micros) / 1_000.0);
    }

    private void fail(String reason) {
        this.failures++;
        RaceProcess.LOGGER.error("NETWORKED_RACE FAIL: {} (scenario {}, round {})", reason, SCENARIOS.get(this.scenarioIndex).name(), this.round);
    }

    private void finish() {
        this.phase = Phase.FINISHED;
        LagSimulator.setTickLag(0);
        ServerSettings.setAll(true);
        RaceProcess.LOGGER.info("NETWORKED_RACE SUMMARY median / worst in ms, from when that player first touched the item");
        RaceProcess.LOGGER.info("NETWORKED_RACE SUMMARY {}", String.format("%-32s | %-10s | %14s | %14s | %14s | %14s | %10s | %7s",
                "scenario", "host/guest", "server gave it", "winner sees it", "winner settled", "loser settled", "taken back", "doubled"));
        this.summary.forEach(line -> RaceProcess.LOGGER.info("NETWORKED_RACE SUMMARY {}", line));
        RaceProcess.LOGGER.info("NETWORKED_RACE SUMMARY {} in {} s", this.failures == 0 ? "PASS" : "FAIL: " + this.failures + " problems", (RaceProcess.now() - this.startedAt) / 1_000_000);
        Minecraft minecraft = Minecraft.getInstance();
        minecraft.execute(() -> RaceProcess.stop(minecraft, this.failures > 0));
    }

    private static String name(ServerPlayer player) {
        return player.getGameProfile().getName();
    }

    private static void createWorld(Minecraft minecraft) {
        GameRules rules = new GameRules();
        rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, null);
        LevelSettings settings = new LevelSettings("Networked race", GameType.SURVIVAL, false, Difficulty.PEACEFUL, true, rules, WorldDataConfiguration.DEFAULT);
        minecraft.createWorldOpenFlows().createFreshLevel(
                "race-" + System.currentTimeMillis(), settings, new WorldOptions(0L, false, false),
                registries -> registries.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).createWorldDimensions(),
                minecraft.screen);
    }
}
