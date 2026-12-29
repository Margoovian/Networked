package dev.networked.server.mining;

/** Added to the server's game mode handler so that it can time digging by packet arrival. */
public interface DigTimer {
    /** Sets the arrival time of the dig packet about to be handled. */
    void networked$setPacketArrival(long nanos);
}
