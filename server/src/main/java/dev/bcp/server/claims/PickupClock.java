package dev.bcp.server.claims;

/** Added to every item entity. Knows when it may be picked up in real time, however slowly the server ticks. */
public interface PickupClock {
    boolean bcp$neverPickable();

    /** In {@link System#nanoTime} terms. Means nothing if {@link #bcp$neverPickable}. */
    long bcp$pickableAtNanos();
}
