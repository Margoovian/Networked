package dev.networked.server.sim;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** Everything that decides how one run goes. The same scenario always gives the same result. */
record Scenario(long seed, Mode mode, int tickWorkMillis, int jitterMillis, boolean forgetAtOnce, double contestedRadius, List<Walker> players, List<Drop> items) {
    static final int NEVER = Integer.MAX_VALUE;
    static final int LONG_AGO = -1;
    static final double DESIGN_RADIUS = 8;

    enum Mode {
        VANILLA, ASK, NETWORKED
    }

    /** Walks in a straight line from {@code from} to {@code to}. {@code hasMod} only matters under Networked. */
    record Walker(int pingMillis, double from, double to, double blocksPerSecond, int startMillis, boolean hasMod) {
        double xAt(double millis) {
            double walked = Math.max(0, millis - this.startMillis) / 1000 * this.blocksPerSecond;
            return walked >= Math.abs(this.to - this.from) ? this.to : this.from + Math.copySign(walked, this.to - this.from);
        }

        double arrivesAtMillis() {
            return this.startMillis + Math.abs(this.to - this.from) / this.blocksPerSecond * 1000;
        }
    }

    record Drop(double x, int spawnMillis, int pickupDelayTicks, int burnsAtMillis, int hopperFromMillis) {}

    /** 50 ms ticks need less than 50 ms of work. Slower servers are busy all the time. */
    static int workFor(int tps) {
        return tps >= 20 ? 20 : 1000 / tps;
    }

    /** Players already standing near an old item step onto it within 200 ms of each other. */
    static Scenario near(long seed, Mode mode, int tps, int... pings) {
        return approach(seed, mode, tps, 3.5, 200, pings);
    }

    /** As {@link #near}, but sprinting in from 16 blocks away. */
    static Scenario rush(long seed, Mode mode, int tps, int... pings) {
        return approach(seed, mode, tps, 16, 200, pings);
    }

    private static Scenario approach(long seed, Mode mode, int tps, double distance, int spreadMillis, int... pings) {
        Random random = new Random(seed);
        List<Walker> players = new ArrayList<>();
        for (int i = 0; i < pings.length; i++) {
            double side = i % 2 == 0 ? 1 : -1;
            players.add(new Walker(pings[i], side * distance, side * 0.5, 5.6, 1000 + random.nextInt(spreadMillis + 1), true));
        }
        return new Scenario(seed, mode, workFor(tps), 0, true, DESIGN_RADIUS, players, List.of(new Drop(0, LONG_AGO, 0, NEVER, NEVER)));
    }

    /** Anything goes: crowds, jitter, fresh drops, fire, hoppers, people walking straight through, vanilla clients. */
    static Scenario random(long seed, Mode mode) {
        Random random = new Random(seed);
        int[] tps = {20, 10, 5, 2};
        int[] delays = {0, 10, 40};
        List<Walker> players = new ArrayList<>();
        for (int i = 1 + random.nextInt(4); i > 0; i--) {
            double side = random.nextBoolean() ? 1 : -1;
            double to = random.nextBoolean() ? side * random.nextDouble() * 1.4 : -side * 6;
            boolean hasMod = random.nextInt(5) > 0;
            players.add(new Walker(random.nextInt(401), side * (2 + random.nextDouble() * 8), to, 4 + random.nextDouble() * 3, random.nextInt(1500), hasMod));
        }
        List<Drop> items = new ArrayList<>();
        for (int i = 1 + random.nextInt(3); i > 0; i--) {
            boolean fresh = random.nextBoolean();
            items.add(new Drop(
                    random.nextDouble() * 2 - 1,
                    fresh ? random.nextInt(2000) : LONG_AGO,
                    fresh ? delays[random.nextInt(3)] : 0,
                    random.nextInt(4) == 0 ? 500 + random.nextInt(3000) : NEVER,
                    random.nextInt(4) == 0 ? 500 + random.nextInt(3000) : NEVER));
        }
        int jitter = random.nextBoolean() ? 0 : random.nextInt(80);
        return new Scenario(seed, mode, workFor(tps[random.nextInt(4)]), jitter, true, DESIGN_RADIUS, players, items);
    }

    Scenario forgettingLate() {
        return new Scenario(this.seed, this.mode, this.tickWorkMillis, this.jitterMillis, false, this.contestedRadius, this.players, this.items);
    }

    Scenario withContestedRadius(double radius) {
        return new Scenario(this.seed, this.mode, this.tickWorkMillis, this.jitterMillis, this.forgetAtOnce, radius, this.players, this.items);
    }
}
