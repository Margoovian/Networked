package dev.networked.client.mining;


/** Added to vanilla's per-level prediction handler, so holds reset together with its sequence numbers. */
public interface PredictionState {
    ActionLedger networked$ledger();

    /** The highest sequence number the server has acknowledged in this level. */
    int networked$lastAcked();
}
