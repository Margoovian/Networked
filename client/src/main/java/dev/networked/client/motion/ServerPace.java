package dev.networked.client.motion;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * Estimates which tick the server is at, as a number that grows evenly.
 *
 * <p>A struggling server stands still and then does the ticks it missed all at once. This estimate goes on at the average
 * speed meanwhile, so that it is about right again when the server has caught up. It either goes on at full speed, or runs ever
 * slower, in case the server does not catch up after all.
 */
final class ServerPace {
    /** In client ticks. Long enough to see a freeze of a second together with the hurry that follows it. */
    private static final int MEASURED_TICKS = 40;

    /** An error shrinks to about a third in this many client ticks. */
    private static final double CORRECTION_TICKS = 20;

    /** In client ticks. If nothing arrives for longer, the server is frozen. */
    private static final int LONGEST_WAIT = 3;

    /** In a freeze, the estimate stops this many ticks ahead. A server does not make up for more than about two seconds. */
    private static final double MOST_TICKS_AHEAD = 40;

    /** Further off than this, for example after {@code /tick sprint}, the estimate starts over. */
    private static final double MOST_TICKS_OFF = 60;

    /** How many of the latest ticks have a known {@link Span}. */
    private static final int REMEMBERED_SPANS = 10;

    /** The real time in which the server did a tick, counted in ticks of average length. It is long if the server froze. */
    record Span(int tick, double start, double end) {}

    private record Arrival(int serverTick, long clientTick) {}

    private final Deque<Arrival> arrivals = new ArrayDeque<>();
    private final Deque<Span> spans = new ArrayDeque<>();
    private final boolean slowsDownInFreezes;
    private long clientTick;
    private double serverTicksPerClientTick = 1;
    private double now;

    /** Real time, counted in ticks of average length. Unlike {@link #now}, it goes on through a freeze. */
    private double elapsed;

    ServerPace(boolean slowsDownInFreezes) {
        this.slowsDownInFreezes = slowsDownInFreezes;
    }

    boolean isKnown() {
        return !this.arrivals.isEmpty();
    }

    /** The latest tick that the server has finished. */
    int latestTick() {
        return this.arrivals.getLast().serverTick();
    }

    /** The estimate for the present client tick. */
    double now() {
        return this.now;
    }

    /** For a tick that is too old to be remembered, this is the oldest one that is. */
    Span spanOf(int tick) {
        if (tick > this.latestTick()) {
            return this.spanInProgress();
        }

        for (Span span : this.spans) {
            if (span.tick() >= tick) {
                return span;
            }
        }

        return this.spans.getLast();
    }

    private Span spanInProgress() {
        return new Span(this.latestTick() + 1, this.spans.getLast().end(), this.elapsed);
    }

    /** 1 on a healthy server, 0.25 at 5 TPS. */
    double serverTicksPerClientTick() {
        return this.serverTicksPerClientTick;
    }

    void onServerTick(int serverTick) {
        if (!this.isKnown() || serverTick < this.latestTick()) {
            this.startOver(serverTick);
            return;
        }

        this.spans.add(new Span(serverTick, this.spans.getLast().end(), this.elapsed));

        if (this.spans.size() > REMEMBERED_SPANS) {
            this.spans.removeFirst();
        }

        if (this.arrivals.getLast().clientTick() == this.clientTick) {
            this.arrivals.removeLast();
        }

        this.arrivals.add(new Arrival(serverTick, this.clientTick));
        this.measure();
    }

    void onClientTick() {
        if (this.isKnown()) {
            this.advance();
        }

        this.clientTick++;
    }

    private void advance() {
        this.elapsed += this.serverTicksPerClientTick;
        double error = this.expectedTick() - this.now;

        if (Math.abs(error) > MOST_TICKS_OFF) {
            this.now += error;
            return;
        }

        boolean isAhead = error < 0;
        boolean keepsLead = isAhead && this.isFrozen() && !this.slowsDownInFreezes;
        double correction = keepsLead ? 0 : error / CORRECTION_TICKS;
        double next = Math.min(this.now + this.serverTicksPerClientTick + correction, this.latestTick() + MOST_TICKS_AHEAD);

        // Never backwards, or mobs would walk backwards.
        this.now = Math.max(this.now, next);
    }

    private boolean isFrozen() {
        return this.clientTicksSinceArrival() > LONGEST_WAIT;
    }

    private long clientTicksSinceArrival() {
        return this.clientTick - this.arrivals.getLast().clientTick();
    }

    private void startOver(int serverTick) {
        this.arrivals.clear();
        this.arrivals.add(new Arrival(serverTick, this.clientTick));
        this.spans.clear();
        this.spans.add(new Span(serverTick, this.elapsed, this.elapsed));
        this.serverTicksPerClientTick = 1;
        this.now = serverTick;
    }

    /** The server is somewhere between its latest tick and the next one, which would have arrived if it were done. */
    private double expectedTick() {
        double partOfNextTick = Math.min(this.clientTicksSinceArrival() * this.serverTicksPerClientTick, 1);

        return this.latestTick() + partOfNextTick;
    }

    private void measure() {
        while (this.arrivals.size() > 2 && this.isSecondOldEnough()) {
            this.arrivals.removeFirst();
        }

        Arrival first = this.arrivals.getFirst();
        Arrival last = this.arrivals.getLast();
        long clientTicks = last.clientTick() - first.clientTick();

        if (clientTicks > 0) {
            this.serverTicksPerClientTick = (double) (last.serverTick() - first.serverTick()) / clientTicks;
        }
    }

    private boolean isSecondOldEnough() {
        var oldest = this.arrivals.iterator();
        oldest.next();

        return oldest.next().clientTick() <= this.clientTick - MEASURED_TICKS;
    }
}
