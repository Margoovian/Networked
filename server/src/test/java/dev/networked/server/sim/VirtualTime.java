package dev.networked.server.sim;

import java.util.PriorityQueue;
import java.util.Random;

/** Runs events in time order. Events at the same moment run in the order they were added. */
final class VirtualTime {
    static final long MS = 1_000_000L;

    private record Event(long at, long order, Runnable action) {}

    private final PriorityQueue<Event> events =
            new PriorityQueue<>((a, b) -> a.at != b.at ? Long.compare(a.at, b.at) : Long.compare(a.order, b.order));
    private long added;
    private long now;

    long now() {
        return this.now;
    }

    void at(long nanos, Runnable action) {
        this.events.add(new Event(Math.max(nanos, this.now), this.added++, action));
    }

    void runUntil(long nanos) {
        while (!this.events.isEmpty() && this.events.peek().at <= nanos) {
            Event event = this.events.poll();
            this.now = event.at;
            event.action.run();
        }
    }

    /** One direction of a TCP connection: jitter can delay packets, but a packet never overtakes an earlier one. */
    final class Link {
        private final long delay;
        private final int jitterMillis;
        private final Random random;
        private long lastArrival;

        Link(int pingMillis, int jitterMillis, Random random) {
            this.delay = pingMillis * MS / 2;
            this.jitterMillis = jitterMillis;
            this.random = random;
        }

        void send(Runnable onArrival) {
            long jitter = this.jitterMillis == 0 ? 0 : (long) (this.random.nextDouble() * this.jitterMillis * MS);
            this.lastArrival = Math.max(this.lastArrival, now() + this.delay + jitter);
            at(this.lastArrival, onArrival);
        }
    }
}
