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
import java.util.concurrent.Executor;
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
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.EntityItemPickupEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;

/** The first player, whose game also runs the server. Drops the items, judges every round and prints the results. */
public final class RaceHost {
    private static final int GUEST_JOIN_LIMIT_MILLIS = 100_000;
    private static final int RUN_LIMIT_MILLIS = 200_000;
    private static final int ROUND_LIMIT_MILLIS = 8_000;
    private static final int LOADING_MILLIS = 2_000;
    private static final long MICROS_PER_MILLI = 1_000L;
    private static final int MICROS_PER_SECOND = 1_000_000;

    /** The item lands here, and both players stand on the same line along the x axis. */
    private static final double ITEM_X = 0.5;
    private static final int LINE_Y = -60;
    private static final double LINE_Z = 0.5;

    private static final String HEADER_FORMAT = "%-32s | %-10s | %14s | %14s | %14s | %14s | %10s | %7s";
    private static final String ROW_FORMAT = "%-32s | %4d/%-5d | %14s | %14s | %14s | %14s | %10d | %7d";

    /**
     * Without {@code contested}, only the guest is near the item, which lies there for a while before they step to it.
     *
     * @param refused the server never hands the item over, so whatever the guest was shown has to be taken back
     */
    private record Scenario(
            String name,
            boolean networked,
            int tickLag,
            int hostPing,
            int guestPing,
            boolean contested,
            int rounds,
            boolean refused) {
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
    public void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }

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

        if (minecraft.player == null || server == null) {
            return;
        }

        RaceProcess.keepChatOpen(minecraft);

        if (!this.portOpened) {
            this.portOpened = true;
            server.execute(() -> openPort(server));
        }
    }

    private static void createWorld(Minecraft minecraft) {
        String folder = "race-" + System.currentTimeMillis();
        GameRules rules = new GameRules();
        rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, null);

        LevelSettings settings = new LevelSettings(
                "Networked race",
                GameType.SURVIVAL,
                false,
                Difficulty.PEACEFUL,
                true,
                rules,
                WorldDataConfiguration.DEFAULT);

        minecraft.createWorldOpenFlows().createFreshLevel(
                folder,
                settings,
                new WorldOptions(0L, false, false),
                registries -> registries.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).createWorldDimensions());
    }

    /**
     * Not {@code publishServer}, because that listens on every network interface. With authentication off, only this
     * machine may connect.
     */
    private static void openPort(IntegratedServer server) {
        try {
            server.setUsesAuthentication(false);
            server.getConnection().startTcpServerListener(InetAddress.getByName(RaceProcess.ADDRESS), RaceProcess.PORT);
            Files.createDirectories(RaceProcess.DIRECTORY);
            Files.createFile(RaceProcess.HOST_READY);
        } catch (IOException exception) {
            throw new IllegalStateException("Could not open the race server", exception);
        }
    }

    @SubscribeEvent
    public void onServerTick(TickEvent.ServerTickEvent event) throws IOException {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }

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
        } else if (now - this.startedAt > RUN_LIMIT_MILLIS * MICROS_PER_MILLI) {
            this.fail("the whole run took too long");
            this.finish();
        } else if (this.phase == Phase.READY) {
            this.prepareRound(server);
        } else if (this.phase == Phase.RACING) {
            this.watchRound(server.overworld(), now);
        }
    }

    private void waitForGuest(MinecraftServer server, long now) {
        if (server.getPlayerCount() != 2) {
            if (now - this.startedAt > GUEST_JOIN_LIMIT_MILLIS * MICROS_PER_MILLI) {
                this.fail("the guest did not join");
                this.finish();
            }

            return;
        }

        if (this.guestJoinedAt == 0) {
            this.guestJoinedAt = now;
        } else if (now - this.guestJoinedAt > LOADING_MILLIS * MICROS_PER_MILLI) {
            this.identifyPlayers(server);
            this.phase = Phase.READY;
        }
    }

    private void identifyPlayers(MinecraftServer server) {
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (server.isSingleplayerOwner(player.getGameProfile())) {
                this.host = player;
            } else {
                this.guest = player;
            }
        }
    }

    private void prepareRound(MinecraftServer server) throws IOException {
        Scenario scenario = SCENARIOS.get(this.scenarioIndex);
        this.phase = Phase.DROPPING;

        ServerSettings.setAll(scenario.networked());
        tellClients(scenario.networked());
        LagSimulator.setTickLag(scenario.tickLag());
        LagSimulator.setPing(this.host, scenario.hostPing());
        LagSimulator.setPing(this.guest, scenario.guestPing());

        ServerLevel level = server.overworld();
        level.getEntities(EntityType.ITEM, Entity::isAlive).forEach(Entity::discard);

        // The item lands at x = 0.5. RaceView makes the lone guest step 1.5 blocks towards it.
        this.place(this.host, scenario.contested() ? -0.6 : -10);
        this.place(this.guest, scenario.contested() ? 1.6 : -2);

        // Items normally drop at any point between two ticks, so do not start from the tick itself.
        int delayMillis = 200 + ThreadLocalRandom.current().nextInt(100);
        Executor later = CompletableFuture.delayedExecutor(delayMillis, TimeUnit.MILLISECONDS);
        later.execute(() -> server.execute(() -> this.drop(server.overworld())));
    }

    private static void tellClients(boolean networked) throws IOException {
        if (networked) {
            Files.deleteIfExists(RaceProcess.VANILLA_ROUND);
        } else if (!Files.exists(RaceProcess.VANILLA_ROUND)) {
            Files.createFile(RaceProcess.VANILLA_ROUND);
        }
    }

    private void place(ServerPlayer player, double x) {
        player.getInventory().clearContent();
        // Send it now, so that the client's inventory is empty before the next item appears.
        player.inventoryMenu.broadcastChanges();

        if (player.position().distanceToSqr(x, LINE_Y, LINE_Z) > 0.0001) {
            player.teleportTo(x, LINE_Y, LINE_Z);
        }
    }

    private void drop(ServerLevel level) {
        this.item = new ItemEntity(level, ITEM_X, LINE_Y, LINE_Z, new ItemStack(Items.DIAMOND), 0, 0, 0);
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
    public void onPickup(PlayerEvent.ItemPickupEvent event) {
        if (event.getOriginalEntity() == this.item && event.getEntity() instanceof ServerPlayer player) {
            this.pickups++;
            this.takenAt = RaceProcess.now();
            this.takenBy = player;
        }
    }

    @SubscribeEvent
    public void beforePickup(EntityItemPickupEvent event) {
        if (this.phase == Phase.RACING && SCENARIOS.get(this.scenarioIndex).refused()) {
            event.setCanceled(true);
        }
    }

    /** Ends the round once every report it needs is there. */
    private void watchRound(ServerLevel level, long now) throws IOException {
        this.checkItemCount(level);

        boolean refused = SCENARIOS.get(this.scenarioIndex).refused();
        String hostName = name(this.host);
        String guestName = name(this.guest);
        int itemId = this.item.getId();

        if (refused && RaceReport.exists(guestName, itemId)) {
            RaceReport guestReport = RaceReport.receive(guestName, itemId);
            this.judgeRefusal(guestReport);
            this.nextRound();
        } else if (RaceReport.exists(hostName, itemId) && RaceReport.exists(guestName, itemId)) {
            RaceReport hostReport = RaceReport.receive(hostName, itemId);
            RaceReport guestReport = RaceReport.receive(guestName, itemId);
            this.judge(hostReport, guestReport);
            this.nextRound();
        } else if (now - this.droppedAt > ROUND_LIMIT_MILLIS * MICROS_PER_MILLI) {
            this.fail("the players' views did not settle");
            this.nextRound();
        }
    }

    /** There must be exactly one item at any time, in the world or in an inventory. Complains once per round. */
    private void checkItemCount(ServerLevel level) {
        int owned = RaceView.count(this.host.getInventory()) + RaceView.count(this.guest.getInventory());
        int lying = 0;

        for (ItemEntity entity : level.getEntities(EntityType.ITEM, Entity::isAlive)) {
            lying += entity.getItem().getCount();
        }

        int total = owned + lying;

        if (total != 1 && !this.countWasWrong) {
            this.countWasWrong = true;
            this.fail("there are " + total + " items instead of 1");
        }
    }

    private void judgeRefusal(RaceReport guestReport) {
        int takenBack = guestReport.takenBack();

        if (this.pickups != 0 || guestReport.endCount() != 0) {
            this.fail("a refused item is still shown: guest sees " + guestReport.endCount() + ", " + this.pickups + " pickups");
        } else if (guestReport.shownAt() == 0 || takenBack != 1) {
            this.fail("a refused item should be shown and taken back once, not " + takenBack + " times");
        }

        this.results.takenBack += takenBack;

        String scenario = SCENARIOS.get(this.scenarioIndex).name();
        RaceProcess.LOGGER.info("NETWORKED_RACE ROUND {} #{} | guest {}", scenario, this.round, this.describe(guestReport));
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
            String hostView = "host sees " + hostReport.endCount() + " and has " + hostCount;
            String guestView = "guest sees " + guestReport.endCount() + " and has " + guestCount;
            this.fail("a player's screen disagrees with the server: " + hostView + ", " + guestView);
            return;
        }

        boolean hostWon = hostCount == 1;
        RaceReport winner = hostWon ? hostReport : guestReport;
        RaceReport loser = hostWon ? guestReport : hostReport;

        if (!this.wentAsSetUp(scenario, hostWon, winner, loser)) {
            this.fail("the round did not go as set up");
            return;
        }

        this.addToResults(scenario, hostWon, winner, loser);
        RaceProcess.LOGGER.info(
                "NETWORKED_RACE ROUND {} #{} | ms after the drop: taken {} by {} | host {} | guest {}",
                scenario.name(),
                this.round,
                this.sinceDrop(this.takenAt),
                hostWon ? "host" : "guest",
                this.describe(hostReport),
                this.describe(guestReport));
    }

    /** A contested item must have been touched by both players, any other item only by the guest. */
    private boolean wentAsSetUp(Scenario scenario, boolean hostWon, RaceReport winner, RaceReport loser) {
        ServerPlayer expectedTaker = hostWon ? this.host : this.guest;
        boolean loserTouchedIt = loser.touchedAt() != 0;

        if (this.takenBy != expectedTaker || winner.touchedAt() == 0) {
            return false;
        }

        if (scenario.contested()) {
            return loserTouchedIt;
        }

        return !hostWon && !loserTouchedIt;
    }

    private void addToResults(Scenario scenario, boolean hostWon, RaceReport winner, RaceReport loser) {
        this.results.serverTook.add(this.takenAt - winner.touchedAt());
        this.results.winnerShown.add(winner.shownAt() - winner.touchedAt());
        this.results.winnerSettled.add(winner.settledAt() - winner.touchedAt());

        if (scenario.contested()) {
            this.results.loserSettled.add(loser.settledAt() - loser.touchedAt());
        }

        if (hostWon) {
            this.results.hostWins++;
        } else {
            this.results.guestWins++;
        }

        this.results.takenBack += winner.takenBack() + loser.takenBack();

        if (winner.mostSeen() > 1 || loser.mostSeen() > 1) {
            this.results.doubled++;
        }
    }

    private String describe(RaceReport report) {
        String touched = this.sinceDrop(report.touchedAt());
        String shown = this.sinceDrop(report.shownAt());
        String settled = this.sinceDrop(report.settledAt());

        return "touch " + touched + ", shown " + shown + ", settled " + settled;
    }

    /** In milliseconds. */
    private String sinceDrop(long time) {
        return time == 0 ? "-" : String.format("%.1f", toMillis(time - this.droppedAt));
    }

    private void nextRound() {
        this.phase = Phase.READY;
        this.round++;

        if (this.round < SCENARIOS.get(this.scenarioIndex).rounds()) {
            return;
        }

        this.finishScenario();
        this.round = 0;

        if (this.scenarioIndex < SCENARIOS.size() - 1) {
            this.scenarioIndex++;
            return;
        }

        this.requireFaster("5 TPS", 0.5);
        this.requireFaster("5 TPS + 80/60ms ping", 0.7);
        this.requireFaster("alone, 5 TPS + 60ms", 0.2);
        this.finish();
    }

    private void finishScenario() {
        Scenario scenario = SCENARIOS.get(this.scenarioIndex);

        this.summary.add(String.format(
                ROW_FORMAT,
                scenario.name(),
                this.results.hostWins,
                this.results.guestWins,
                medianAndWorst(this.results.serverTook),
                medianAndWorst(this.results.winnerShown),
                medianAndWorst(this.results.winnerSettled),
                medianAndWorst(this.results.loserSettled),
                this.results.takenBack,
                this.results.doubled));

        if (!scenario.refused() && this.results.takenBack + this.results.doubled > 0) {
            this.fail("items were taken back or shown twice");
        }

        this.finished.put(scenario.name(), this.results);
        this.results = new Results();
    }

    /**
     * Otherwise this test would pass even if the mod did nothing.
     *
     * @param largestShare how much of vanilla's median time Networked may take at most
     */
    private void requireFaster(String scenario, double largestShare) {
        List<Long> vanilla = this.finished.get(scenario + ", vanilla").winnerShown;
        List<Long> networked = this.finished.get(scenario + ", Networked").winnerShown;
        boolean incomplete = networked.isEmpty() || vanilla.isEmpty();

        if (incomplete || median(networked) > median(vanilla) * largestShare) {
            this.fail("Networked is not clearly faster than vanilla: " + scenario);
        }
    }

    private static double median(List<Long> times) {
        List<Long> sorted = times.stream().sorted().toList();
        int middle = sorted.size() / 2;

        if (sorted.size() % 2 == 1) {
            return sorted.get(middle);
        }

        return (sorted.get(middle - 1) + sorted.get(middle)) / 2.0;
    }

    /** Takes microseconds and prints milliseconds. */
    private static String medianAndWorst(List<Long> times) {
        if (times.isEmpty()) {
            return "-";
        }

        return String.format("%.0f / %.0f", toMillis(median(times)), toMillis(Collections.max(times)));
    }

    private static double toMillis(double micros) {
        return micros / MICROS_PER_MILLI;
    }

    private void fail(String reason) {
        this.failures++;
        String scenario = SCENARIOS.get(this.scenarioIndex).name();
        RaceProcess.LOGGER.error("NETWORKED_RACE FAIL: {} (scenario {}, round {})", reason, scenario, this.round);
    }

    private void finish() {
        this.phase = Phase.FINISHED;
        LagSimulator.setTickLag(0);
        ServerSettings.setAll(true);
        this.printSummary();

        Minecraft minecraft = Minecraft.getInstance();
        minecraft.execute(() -> RaceProcess.stop(minecraft, this.failures > 0));
    }

    private void printSummary() {
        String header = String.format(
                HEADER_FORMAT,
                "scenario",
                "host/guest",
                "server gave it",
                "winner sees it",
                "winner settled",
                "loser settled",
                "taken back",
                "doubled");

        RaceProcess.LOGGER.info("NETWORKED_RACE SUMMARY median / worst in ms, from when that player first touched the item");
        RaceProcess.LOGGER.info("NETWORKED_RACE SUMMARY {}", header);
        this.summary.forEach(line -> RaceProcess.LOGGER.info("NETWORKED_RACE SUMMARY {}", line));

        String verdict = this.failures == 0 ? "PASS" : "FAIL: " + this.failures + " problems";
        long seconds = (RaceProcess.now() - this.startedAt) / MICROS_PER_SECOND;
        RaceProcess.LOGGER.info("NETWORKED_RACE SUMMARY {} in {} s", verdict, seconds);
    }

    private static String name(ServerPlayer player) {
        return player.getGameProfile().getName();
    }
}
