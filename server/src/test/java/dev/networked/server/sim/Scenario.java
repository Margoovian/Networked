package dev.networked.server.sim;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** Everything that decides how one run goes. The same scenario always gives the same result. */
record Scenario(
        long seed,
        Mode mode,
        int tickWorkMillis,
        int jitterMillis,
        boolean forgetAtOnce,
        double contestedRadius,
        List<Walker> players,
        List<Drop> items) {
    static final int NEVER = Integer.MAX_VALUE;
    static final int LONG_AGO = -1;
    static final double DESIGN_RADIUS = 8;

    private static final int MILLIS_PER_SECOND = 1000;
    private static final int FULL_TPS = 20;
    private static final int HEALTHY_WORK_MILLIS = 20;

    private static final double NEAR_DISTANCE = 3.5;
    private static final double RUSH_DISTANCE = 16;
    private static final double SPRINT_BLOCKS_PER_SECOND = 5.6;
    /** How far apart the first and the last player may set off. */
    private static final int START_SPREAD_MILLIS = 200;

    enum Mode {
        VANILLA, ASK, NETWORKED
    }

    /** Walks in a straight line from {@code from} to {@code to}. {@code hasMod} only matters under Networked. */
    record Walker(int pingMillis, double from, double to, double blocksPerSecond, int startMillis, boolean hasMod) {
        double xAt(double millis) {
            double route = this.to - this.from;
            double walked = Math.max(0, millis - this.startMillis) / MILLIS_PER_SECOND * this.blocksPerSecond;

            if (walked >= Math.abs(route)) {
                return this.to;
            }

            return this.from + Math.copySign(walked, route);
        }

        double arrivesAtMillis() {
            return this.startMillis + Math.abs(this.to - this.from) / this.blocksPerSecond * MILLIS_PER_SECOND;
        }
    }

    record Drop(double x, int spawnMillis, int pickupDelayTicks, int burnsAtMillis, int hopperFromMillis) {}

    /** 50 ms ticks need less than 50 ms of work. Slower servers are busy all the time. */
    static int workFor(int tps) {
        return tps >= FULL_TPS ? HEALTHY_WORK_MILLIS : MILLIS_PER_SECOND / tps;
    }

    /** Players already standing near an old item step onto it within 200 ms of each other. */
    static Scenario near(long seed, Mode mode, int tps, int... pings) {
        return approach(seed, mode, tps, NEAR_DISTANCE, pings);
    }

    /** As {@link #near}, but sprinting in from 16 blocks away. */
    static Scenario rush(long seed, Mode mode, int tps, int... pings) {
        return approach(seed, mode, tps, RUSH_DISTANCE, pings);
    }

    /** Players come from alternating sides and stop half a block before the item. */
    private static Scenario approach(long seed, Mode mode, int tps, double distance, int... pings) {
        Random random = new Random(seed);
        List<Walker> players = new ArrayList<>();

        for (int i = 0; i < pings.length; i++) {
            double side = i % 2 == 0 ? 1 : -1;
            double from = side * distance;
            double to = side * 0.5;
            int startMillis = 1000 + random.nextInt(START_SPREAD_MILLIS + 1);
            players.add(new Walker(pings[i], from, to, SPRINT_BLOCKS_PER_SECOND, startMillis, true));
        }

        Drop oldItem = new Drop(0, LONG_AGO, 0, NEVER, NEVER);
        return new Scenario(seed, mode, workFor(tps), 0, true, DESIGN_RADIUS, players, List.of(oldItem));
    }

    /**
     * Anything goes: crowds, jitter, fresh drops, fire, hoppers, people walking straight through, vanilla clients.
     *
     * <p>The order of the random draws, here and in the methods below, decides what each seed means.
     */
    static Scenario random(long seed, Mode mode) {
        Random random = new Random(seed);

        int playerCount = 1 + random.nextInt(4);
        List<Walker> players = new ArrayList<>();

        for (int i = 0; i < playerCount; i++) {
            players.add(randomWalker(random));
        }

        int itemCount = 1 + random.nextInt(3);
        List<Drop> items = new ArrayList<>();

        for (int i = 0; i < itemCount; i++) {
            items.add(randomDrop(random));
        }

        int jitterMillis = random.nextBoolean() ? 0 : random.nextInt(80);
        int tps = pickOne(random, 20, 10, 5, 2);
        return new Scenario(seed, mode, workFor(tps), jitterMillis, true, DESIGN_RADIUS, players, items);
    }

    private static Walker randomWalker(Random random) {
        double side = random.nextBoolean() ? 1 : -1;
        boolean stopsNearItems = random.nextBoolean();
        double to = stopsNearItems ? side * random.nextDouble() * 1.4 : -side * 6;
        boolean hasMod = random.nextInt(5) > 0;

        int pingMillis = random.nextInt(401);
        double from = side * (2 + random.nextDouble() * 8);
        double blocksPerSecond = 4 + random.nextDouble() * 3;
        int startMillis = random.nextInt(1500);
        return new Walker(pingMillis, from, to, blocksPerSecond, startMillis, hasMod);
    }

    private static Drop randomDrop(Random random) {
        boolean fresh = random.nextBoolean();
        double x = random.nextDouble() * 2 - 1;
        int spawnMillis = fresh ? random.nextInt(2000) : LONG_AGO;
        int pickupDelayTicks = fresh ? pickOne(random, 0, 10, 40) : 0;
        int burnsAtMillis = randomMishapMillis(random);
        int hopperFromMillis = randomMishapMillis(random);
        return new Drop(x, spawnMillis, pickupDelayTicks, burnsAtMillis, hopperFromMillis);
    }

    /** When fire or a hopper gets to an item. Three out of four times it never does. */
    private static int randomMishapMillis(Random random) {
        boolean happens = random.nextInt(4) == 0;
        return happens ? 500 + random.nextInt(3000) : NEVER;
    }

    private static int pickOne(Random random, int... choices) {
        return choices[random.nextInt(choices.length)];
    }

    Scenario forgettingLate() {
        return new Scenario(
                this.seed,
                this.mode,
                this.tickWorkMillis,
                this.jitterMillis,
                false,
                this.contestedRadius,
                this.players,
                this.items);
    }

    Scenario withContestedRadius(double radius) {
        return new Scenario(
                this.seed,
                this.mode,
                this.tickWorkMillis,
                this.jitterMillis,
                this.forgetAtOnce,
                radius,
                this.players,
                this.items);
    }
}
