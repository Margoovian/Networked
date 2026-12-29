package dev.networked.server.sim;

import java.util.Comparator;
import java.util.PriorityQueue;
import java.util.Random;

/** Runs events in time order. Events at the same moment run in the order they were added. */
final class VirtualTime {
    static final long MILLISECOND = 1_000_000L;

    private record Event(long at, long order, Runnable action) {}

    private final PriorityQueue<Event> events = new PriorityQueue<>(Comparator.comparingLong(Event::at).thenComparingLong(Event::order));
    private long nextOrder;
    private long now;

    long now() {
        return this.now;
    }

    /** Runs the action at the given time, or as soon as possible if that has passed. */
    void at(long nanos, Runnable action) {
        long notInThePast = Math.max(nanos, this.now);
        this.events.add(new Event(notInThePast, this.nextOrder, action));
        this.nextOrder++;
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
            this.delay = pingMillis * MILLISECOND / 2;
            this.jitterMillis = jitterMillis;
            this.random = random;
        }

        void send(Runnable onArrival) {
            long arrival = now() + this.delay + this.nextJitter();
            this.lastArrival = Math.max(this.lastArrival, arrival);
            at(this.lastArrival, onArrival);
        }

        private long nextJitter() {
            if (this.jitterMillis == 0) {
                return 0;
            }

            return (long) (this.random.nextDouble() * this.jitterMillis * MILLISECOND);
        }
    }
}
