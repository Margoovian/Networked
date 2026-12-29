package dev.networked.server.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.networked.common.protocol.ClaimStatus;
import dev.networked.server.claims.ClaimTable;
import dev.networked.server.sim.Scenario.Mode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Races players for an item in {@link PickupSim}, many times over, and checks what docs/DESIGN.md promises. */
class PickupRaceTest {
    private static final int RUNS = 300;
    private static final int RANDOM_RUNS = 20_000;
    private static final int[] TPS_VALUES = {20, 10, 5, 2};

    private interface Setup {
        Scenario make(long seed);
    }

    /** What many runs of one situation looked like. Times are in ms after the player touched the item. */
    private static final class Stats {
        final List<Double> results = new ArrayList<>();
        final List<Double> truths = new ArrayList<>();
        final List<Double> winnerResults = new ArrayList<>();
        final List<Double> winnerTruths = new ArrayList<>();
        final List<Double> loserResults = new ArrayList<>();
        final List<Double> loserTruths = new ArrayList<>();
        int touches;
        int takenBack;
        int firstTouchWon;
        int staleGrants;

        static Stats of(int runs, Setup setup) {
            Stats stats = new Stats();

            for (long seed = 0; seed < runs; seed++) {
                stats.add(new PickupSim(setup.make(seed)).run());
            }

            return stats;
        }

        private void add(PickupSim sim) {
            this.staleGrants += sim.staleGrants;
            PickupSim.View firstToTouch = null;

            for (PickupSim.Client client : sim.clients()) {
                PickupSim.View view = client.views[0];

                if (view.touchedAt < 0 || view.truthAt < 0) {
                    continue;
                }

                this.add(view);

                if (firstToTouch == null || view.touchedAt < firstToTouch.touchedAt) {
                    firstToTouch = view;
                }
            }

            if (firstToTouch != null && firstToTouch.owned) {
                this.firstTouchWon++;
            }
        }

        private void add(PickupSim.View view) {
            this.touches++;

            if (view.takenBack > 0) {
                this.takenBack++;
            }

            double result = millisBetween(view.touchedAt, view.resultAt);
            double truth = millisBetween(view.touchedAt, view.truthAt);
            this.results.add(result);
            this.truths.add(truth);

            if (view.owned) {
                this.winnerResults.add(result);
                this.winnerTruths.add(truth);
            } else {
                this.loserResults.add(result);
                this.loserTruths.add(truth);
            }
        }

        double takenBackPercent() {
            return 100.0 * this.takenBack / this.touches;
        }
    }

    private static double millisBetween(long start, long end) {
        return (end - start) / (double) VirtualTime.MILLISECOND;
    }

    private static double percentile(List<Double> values, double percent) {
        if (values.isEmpty()) {
            return Double.NaN;
        }

        List<Double> sorted = values.stream().sorted().toList();
        int rank = (int) Math.ceil(percent / 100 * sorted.size());
        return sorted.get(rank - 1);
    }

    private static double median(List<Double> values) {
        return percentile(values, 50);
    }

    private static double max(List<Double> values) {
        return percentile(values, 100);
    }

    // ---- Invariants ----

    /** {@link PickupSim} checks itself while and after it runs. The error message contains the seed. */
    @ParameterizedTest
    @EnumSource(Mode.class)
    void randomRunsKeepTheInvariants(Mode mode) {
        int staleGrants = 0;
        int wrongDenials = 0;

        for (long seed = 0; seed < RANDOM_RUNS; seed++) {
            Scenario scenario = Scenario.random(seed, mode);
            PickupSim sim = new PickupSim(scenario).run();
            staleGrants += sim.staleGrants;
            wrongDenials += sim.wrongDenials;
        }

        if (mode == Mode.NETWORKED) {
            System.out.printf(
                    "%d random Networked runs: %d stale grants, %d denials of a free item within reach%n",
                    RANDOM_RUNS,
                    staleGrants,
                    wrongDenials);
            assertEquals(0, staleGrants);
        }
    }

    // ---- Headline claims ----

    @ParameterizedTest
    @ValueSource(ints = {20, 10, 5, 2})
    void contestedAnswerTakesOnePingAtAnyTps(int tps) {
        for (long seed = 0; seed < RUNS; seed++) {
            PickupSim sim = new PickupSim(Scenario.near(seed, Mode.NETWORKED, tps, 60, 180)).run();

            assertTrue(took(sim, 0) <= 60, "seed " + seed);
            assertTrue(took(sim, 1) <= 180, "seed " + seed);
        }
    }

    /** How many ms the client waited for a result after touching the item, or 0 if it never touched it. */
    private static double took(PickupSim sim, int client) {
        PickupSim.View view = sim.client(client).views[0];
        return view.touchedAt < 0 ? 0 : millisBetween(view.touchedAt, view.resultAt);
    }

    /** GRANTED is only a reservation. The winner's certainty still waits for the main thread. */
    @Test
    void winnersCertaintyStillDependsOnTps() {
        Stats slow = Stats.of(RUNS, seed -> Scenario.near(seed, Mode.NETWORKED, 2, 60, 60));

        assertEquals(60, max(slow.winnerResults), 0.01);
        assertEquals(60, max(slow.loserTruths), 0.01);
        assertTrue(median(slow.winnerTruths) > 200);
        assertTrue(max(slow.winnerTruths) <= 60 + 500);
    }

    @Test
    void askingTheOtherClientIsSlowerForTheWinner() {
        int[][] pingPairs = {{40, 40}, {40, 200}, {200, 200}};

        for (int[] pings : pingPairs) {
            Stats ask = Stats.of(RUNS, seed -> Scenario.near(seed, Mode.ASK, 20, pings));
            Stats networked = Stats.of(RUNS, seed -> Scenario.near(seed, Mode.NETWORKED, 20, pings));

            assertEquals(pings[0] + pings[1], median(ask.winnerResults), 0.01);
            assertTrue(median(networked.winnerResults) <= Math.max(pings[0], pings[1]));
        }
    }

    @Test
    void uncontestedPickupIsInstantAndNeverTakenBack() {
        for (int tps : TPS_VALUES) {
            Stats alone = Stats.of(RUNS, seed -> Scenario.near(seed, Mode.NETWORKED, tps, 200));

            assertEquals(0, max(alone.results));
            assertEquals(0, alone.takenBack);
        }
    }

    // ---- Why the design is the way it is ----

    /**
     * If a taken item stayed in the published copy until the next tick, whoever claimed it in that gap would be told
     * GRANTED, see the item, and lose it again. That is why ClaimTable has markTaken and markGone.
     */
    @Test
    void takenItemsMustLeaveThePublishedCopyAtOnce() {
        Stats late = Stats.of(RUNS, seed -> Scenario.near(seed, Mode.NETWORKED, 20, 40, 40).forgettingLate());
        Stats atOnce = Stats.of(RUNS, seed -> Scenario.near(seed, Mode.NETWORKED, 20, 40, 40));

        System.out.printf(
                Locale.ROOT,
                "Stale grants in %d races at 20 TPS: %d if taken items are forgotten on the next tick, %d as designed%n",
                RUNS,
                late.staleGrants,
                atOnce.staleGrants);

        assertTrue(late.staleGrants > 0);
        assertEquals(late.staleGrants, late.takenBack);
        assertEquals(0, atOnce.staleGrants);
        assertEquals(0, atOnce.takenBack);
    }

    /**
     * Clients see each other late: a ping, two waits for the main thread and vanilla's every-second-tick position
     * updates. On a slow server a sprinting rival is on the item before they appear within four blocks of it.
     */
    @Test
    void fourBlocksIsTooCloseToNoticeSprintersOnASlowServer() {
        double[] radii = {4, 6, 8, 12};
        StringBuilder report = new StringBuilder("Pickups taken back when two players sprint in, 100 ms ping, by contested radius:\n");

        for (int tps : TPS_VALUES) {
            report.append(String.format("%3d TPS", tps));

            for (double radius : radii) {
                Setup sprintIn = seed -> Scenario.rush(seed, Mode.NETWORKED, tps, 100, 100).withContestedRadius(radius);
                Stats stats = Stats.of(RUNS, sprintIn);
                report.append(String.format(Locale.ROOT, "  %2.0f blocks %3.0f%%", radius, stats.takenBackPercent()));

                if (radius == 4 && tps <= 5) {
                    assertTrue(stats.takenBackPercent() > 10);
                } else if (radius == Scenario.DESIGN_RADIUS && tps >= 5) {
                    assertEquals(0, stats.takenBack);
                }
            }

            report.append('\n');
        }

        System.out.println(report);
    }

    /** Vanilla's pickup box reaches 1.425 blocks along both axes and 2.3 blocks up, so its corners are over 2 blocks away. */
    @Test
    void claimTableAcceptsWhateverVanillaWouldPickUp() {
        ClaimTable table = new ClaimTable();
        UUID player = new UUID(0, 1);
        ClaimTable.Item onLedgeTwoBlocksUp = new ClaimTable.Item(1, "world", 1.2, 2.0, 0, 0, null);
        ClaimTable.PlayerSpot spot = new ClaimTable.PlayerSpot("world", 0, 0, 0);

        table.publish(Map.of(1, onLedgeTwoBlocksUp), Map.of(player, spot), 0);

        assertEquals(ClaimStatus.GRANTED, table.claim(player, 1, 0).status());
    }

    // ---- The table ----

    /** One situation to compare the modes in. Players sprint in from afar if {@code rush}, or else start near the item. */
    private record Row(String name, int[] pings, boolean rush) {
        Stats play(Mode mode, int tps) {
            if (this.rush) {
                return Stats.of(RUNS, seed -> Scenario.rush(seed, mode, tps, this.pings));
            }

            return Stats.of(RUNS, seed -> Scenario.near(seed, mode, tps, this.pings));
        }
    }

    @Test
    void printComparison() throws IOException {
        Row[] rows = {
            new Row("40/40", new int[] {40, 40}, false),
            new Row("40/200", new int[] {40, 200}, false),
            new Row("200/200", new int[] {200, 200}, false),
            new Row("rush 100/100", new int[] {100, 100}, true),
            new Row("alone 100", new int[] {100}, false),
        };

        StringBuilder table = new StringBuilder();
        StringBuilder csv = new StringBuilder();
        appendTableHeader(table);
        appendCsvHeader(csv);

        for (int tps : TPS_VALUES) {
            for (Row row : rows) {
                table.append(String.format("%n%3d %-12s", tps, row.name));

                for (Mode mode : Mode.values()) {
                    Stats stats = row.play(mode, tps);
                    appendTableCell(table, stats);
                    appendCsvLines(csv, tps, row, mode, stats);
                }
            }
        }

        System.out.println(table);

        Path file = Path.of("build", "sim-results.csv");
        Files.createDirectories(file.getParent());
        Files.writeString(file, csv);
    }

    private static void appendTableHeader(StringBuilder table) {
        table.append("ms after touching the item, median/95th percentile. back = saw the item, then lost it\n");
        table.append(String.format("%3s %-12s", "TPS", "pings"));

        for (Mode mode : Mode.values()) {
            table.append(String.format(" | %-7s %-9s %-4s", mode + " saw", "certain", "back"));
        }
    }

    private static void appendTableCell(StringBuilder table, Stats stats) {
        String saw = medianAndHigh(stats.results, "/");
        String certain = medianAndHigh(stats.truths, "/");
        table.append(String.format(Locale.ROOT, " | %-11s %-9s %3.0f%%", saw, certain, stats.takenBackPercent()));
    }

    private static void appendCsvHeader(StringBuilder csv) {
        csv.append("tps,pings,mode,who,players,");
        csv.append("result_median_ms,result_p95_ms,certain_median_ms,certain_p95_ms,");
        csv.append("taken_back_percent,first_to_touch_won_percent\n");
    }

    private static void appendCsvLines(StringBuilder csv, int tps, Row row, Mode mode, Stats stats) {
        double firstTouchWonPercent = 100.0 * stats.firstTouchWon / RUNS;
        String start = tps + "," + row.name + "," + mode + ",";
        String end = String.format(Locale.ROOT, ",%.1f,%.1f%n", stats.takenBackPercent(), firstTouchWonPercent);

        csv.append(start).append("all,").append(csvTimes(stats.results, stats.truths)).append(end);
        csv.append(start).append("winner,").append(csvTimes(stats.winnerResults, stats.winnerTruths)).append(end);

        if (row.pings.length > 1) {
            csv.append(start).append("loser,").append(csvTimes(stats.loserResults, stats.loserTruths)).append(end);
        }
    }

    private static String csvTimes(List<Double> results, List<Double> truths) {
        return results.size() + "," + medianAndHigh(results, ",") + "," + medianAndHigh(truths, ",");
    }

    /** The median and the 95th percentile. */
    private static String medianAndHigh(List<Double> values, String separator) {
        return String.format(Locale.ROOT, "%.0f%s%.0f", median(values), separator, percentile(values, 95));
    }
}
