package dev.networked.server.lane;

/** Measures the work that would not exist without this mod. Handling a packet is not part of it: vanilla has to do that too. */
public final class Cost {
    private static final long WINDOW_NANOS = 60_000_000_000L;
    private static final double NANOS_PER_SECOND = 1e9;

    /** Shares of the server's time, from 0 to 1. */
    public record Shares(double extraTicks, double results, double looking, double seconds, int ticksMadeUp, int ticksLost) {
        public double total() {
            return this.extraTicks + this.results + this.looking;
        }
    }

    // The fields below belong to the server thread. These three are in nanoseconds.
    static long extraTicks;
    static long results;
    static long looking;

    /** Player ticks that a slow server left out: how many were added, and how many never came. */
    static int ticksMadeUp;
    static double ticksLost;

    private static long windowStart = System.nanoTime();
    private static Shares lastWindow;

    private Cost() {}

    /** The last full minute, or what there is of the first one. */
    public static Shares shares() {
        return lastWindow == null ? current(System.nanoTime()) : lastWindow;
    }

    static void onTick() {
        long now = System.nanoTime();

        if (now - windowStart > WINDOW_NANOS) {
            lastWindow = current(now);
            restart(now);
        }
    }

    /** Forgets everything measured so far. */
    public static void restart() {
        lastWindow = null;
        restart(System.nanoTime());
    }

    private static void restart(long now) {
        extraTicks = 0;
        results = 0;
        looking = 0;
        ticksMadeUp = 0;
        ticksLost = 0;

        windowStart = now;
    }

    private static Shares current(long now) {
        double time = Math.max(now - windowStart, 1);
        double seconds = time / NANOS_PER_SECOND;

        return new Shares(extraTicks / time, results / time, looking / time, seconds, ticksMadeUp, (int) ticksLost);
    }
}
