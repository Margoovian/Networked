package dev.networked.common.protocol;

/** What became of a claim. {@link #GRANTED} is followed by one final status. The others are final. */
public enum ClaimStatus {
    /** The item is reserved for this player. Sent straight from the network thread, without waiting for a tick. */
    GRANTED,

    /** The item is in the player's inventory. Sent after the inventory update, on the same connection. */
    COMMITTED,

    /** Someone else has it, or this player may not have it. */
    DENIED,

    /** Nobody may pick it up yet. Try again after {@code retryAfterMillis}. */
    TOO_EARLY,

    /** It was granted, but could not be handed over: it burned, the inventory was full, another mod refused, etc. */
    REVOKED,

    /** This server does not decide claims, so there is no point in sending more. Vanilla handles pickups. */
    DISABLED;

    public boolean isFinal() {
        return this != GRANTED;
    }
}
