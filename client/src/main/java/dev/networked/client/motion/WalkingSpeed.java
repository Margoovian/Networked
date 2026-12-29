package dev.networked.client.motion;

import java.util.ArrayDeque;
import java.util.Deque;

/** How fast a mob usually walks, in blocks per server tick. The latest speed alone may be that of a mob that just turned. */
final class WalkingSpeed {
    /** Two seconds of updates. */
    private static final int REMEMBERED = 13;

    /** Slower than this, a mob is about to stop. */
    private static final double SLOWEST = 0.03;

    /** Faster than this, a mob was hit or fell. */
    private static final double FASTEST = 0.4;

    private final Deque<Double> speeds = new ArrayDeque<>();
    private double typical;

    void add(double speed) {
        if (speed < SLOWEST || speed > FASTEST) {
            return;
        }

        this.speeds.add(speed);

        if (this.speeds.size() > REMEMBERED) {
            this.speeds.removeFirst();
        }

        this.typical = this.speeds.stream().sorted().skip(this.speeds.size() / 2).findFirst().orElseThrow();
    }

    /** {@code latest} is the answer for a mob that has not walked yet. */
    double typicalOr(double latest) {
        return this.speeds.isEmpty() ? latest : this.typical;
    }
}
