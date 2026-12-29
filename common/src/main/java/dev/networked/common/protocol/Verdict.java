package dev.networked.common.protocol;

/** The server's answer to an action the client has already shown as done. */
public enum Verdict {
    /** The action happened. */
    ACCEPTED,

    /** The server has not decided yet. The client keeps showing its prediction. */
    PENDING,

    /** The action did not happen. The client returns to the server's state. */
    REJECTED
}
