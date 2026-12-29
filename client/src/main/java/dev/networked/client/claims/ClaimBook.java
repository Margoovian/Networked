package dev.networked.client.claims;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntPredicate;
import org.jetbrains.annotations.Nullable;

/** Which dropped items this client has claimed, and when it may claim an item again. Times are in milliseconds. */
final class ClaimBook {
    static final long ANSWER_TIMEOUT = 3_000;

    /** Longer, because the server hands the item over on its main thread, which may be the slow one. */
    static final long COMMIT_TIMEOUT = 10_000;

    static final long FIRST_BACK_OFF = 500;
    static final long MAX_BACK_OFF = 8_000;
    static final long PAUSE_AFTER_COMMIT = 250;
    static final long MIN_RETRY = 50;

    /** Far past the point where MAX_BACK_OFF applies. Keeps the shift from overflowing. */
    private static final int MAX_DOUBLINGS = 10;

    static final int SETTLED_TICKS = 40;

    /** On a slow server other players appear late, so a sprinting rival is closer than they look. */
    static final double CONTEST_RANGE = 8.0;

    /** One request for one item entity, from sending it until the server's final answer. */
    static final class Claim {
        final int id;
        final int entityId;
        private long deadline;

        /** The item entity is not drawn. */
        boolean hidden;

        /** We played the pickup animation, and vanilla has not asked for it yet. */
        boolean animated;

        /** Vanilla said that we picked it up. */
        boolean taken;

        private Claim(int id, int entityId, long deadline) {
            this.id = id;
            this.entityId = entityId;
            this.deadline = deadline;
        }
    }

    /** How long to leave an item alone, and how many claims for it have failed since the last success. */
    private record Rest(long until, int failures) {}

    // Never reset, so an answer meant for an earlier world cannot match a new claim.
    private static int nextId = 1;

    // All three are keyed by entity id.
    private final Map<Integer, Claim> claims = new HashMap<>();
    private final Map<Integer, Rest> rests = new HashMap<>();
    private final Set<Integer> revoked = new HashSet<>();

    /** Whether to show the pickup before the server answers. */
    static boolean predictAtOnce(int ticksVisible, double nearestRivalDistance, boolean failedBefore) {
        return ticksVisible >= SETTLED_TICKS && nearestRivalDistance > CONTEST_RANGE && !failedBefore;
    }

    boolean mayClaim(int entityId, long now) {
        Rest rest = this.rests.get(entityId);
        boolean rested = rest == null || now >= rest.until;

        return rested && !this.claims.containsKey(entityId);
    }

    boolean failedBefore(int entityId) {
        Rest rest = this.rests.get(entityId);
        return rest != null && rest.failures > 0;
    }

    /** Granted but not handed over once already, so do not show it again before it is certain. */
    boolean revokedBefore(int entityId) {
        return this.revoked.contains(entityId);
    }

    void revoked(int entityId) {
        this.revoked.add(entityId);
    }

    Claim open(int entityId, long now) {
        Claim claim = new Claim(nextId, entityId, now + ANSWER_TIMEOUT);
        nextId++;

        this.claims.put(entityId, claim);
        return claim;
    }

    @Nullable
    Claim byEntity(int entityId) {
        return this.claims.get(entityId);
    }

    /** Null if the answer is late or unknown. */
    @Nullable
    Claim find(int claimId, int entityId) {
        Claim claim = this.claims.get(entityId);
        boolean matches = claim != null && claim.id == claimId;

        return matches ? claim : null;
    }

    boolean isEmpty() {
        return this.claims.isEmpty();
    }

    void granted(Claim claim, long now) {
        claim.deadline = now + COMMIT_TIMEOUT;
    }

    void committed(Claim claim, long now) {
        this.claims.remove(claim.entityId, claim);
        this.rests.put(claim.entityId, new Rest(now + PAUSE_AFTER_COMMIT, 0));
    }

    /** @param retryAfter how long the server asked us to wait, or 0 to back off for longer after every failure */
    void failed(Claim claim, long now, int retryAfter) {
        this.claims.remove(claim.entityId, claim);

        Rest previousRest = this.rests.get(claim.entityId);
        int earlierFailures = previousRest == null ? 0 : previousRest.failures;
        long wait = retryAfter > 0 ? Math.max(MIN_RETRY, retryAfter) : backOff(earlierFailures);

        this.rests.put(claim.entityId, new Rest(now + wait, earlierFailures + 1));
    }

    /** Doubles with every earlier failure, up to a limit. */
    private static long backOff(int earlierFailures) {
        int doublings = Math.min(earlierFailures, MAX_DOUBLINGS);
        return Math.min(MAX_BACK_OFF, FIRST_BACK_OFF << doublings);
    }

    List<Claim> overdue(long now) {
        List<Claim> overdue = new ArrayList<>(this.claims.values());
        overdue.removeIf(claim -> now < claim.deadline);
        return overdue;
    }

    /** Entity ids are not reused within a level, so waits for entities that are gone can go too. */
    void forgetGone(IntPredicate exists) {
        this.rests.keySet().removeIf(entityId -> !exists.test(entityId));
        this.revoked.removeIf(entityId -> !exists.test(entityId));
    }
}
