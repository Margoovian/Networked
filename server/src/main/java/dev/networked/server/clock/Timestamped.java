package dev.networked.server.clock;

/** A packet that remembers when it reached the server, before it waited for the tick loop. */
public interface Timestamped {
    /** Records the arrival time. Only the first call has an effect. */
    void networked$markArrival(long nanos);

    long networked$arrivalNanos();
}
