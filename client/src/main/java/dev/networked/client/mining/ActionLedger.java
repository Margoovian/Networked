package dev.networked.client.mining;

import java.util.HashMap;
import java.util.Map;

/**
 * Client-side record of predicted actions the server has marked {@code PENDING}.
 *
 * <p>Vanilla drops a prediction as soon as the server has seen the action, even if the server has not decided yet.
 * While an action is held here its prediction stays visible. Every hold has a deadline, so a lost answer can never
 * leave the client permanently out of step with the server.
 */
public final class ActionLedger {
    private final Map<Integer, Long> deadlines = new HashMap<>();

    public void hold(int actionId, long deadlineMillis) {
        this.deadlines.put(actionId, deadlineMillis);
    }

    public boolean isPending(int actionId) {
        return this.deadlines.containsKey(actionId);
    }

    /** @return whether the action was being held */
    public boolean settle(int actionId) {
        return this.deadlines.remove(actionId) != null;
    }

    /**
     * Releases every hold whose deadline has passed.
     *
     * @return whether any was released
     */
    public boolean expire(long nowMillis) {
        return this.deadlines.values().removeIf(deadline -> deadline <= nowMillis);
    }
}
