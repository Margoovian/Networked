package dev.networked.server.claims;

import dev.networked.common.protocol.ClaimStatus;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.jetbrains.annotations.Nullable;

/**
 * Decides who gets a dropped item without waiting for the tick loop.
 *
 * <p>The server thread {@link #publish publishes} a copy of the relevant world state every tick. Network threads
 * {@link #claim} against that copy, and the first valid claim wins. A grant is only a reservation: the server thread
 * must still hand the item over, check everything against the real world, and then {@link #release} the claim.
 */
public final class ClaimTable {
    /** From the middle of a player to the middle of an item in the furthest corner of vanilla's pickup box. */
    private static final double BASE_REACH = 2.6;

    /** The copy of the world may be a slow tick old, so allow for the distance covered since at a fast sprint. */
    private static final double BLOCKS_PER_SECOND = 8.0;

    static final double MAX_REACH = 8.0;

    /** How long to remember who picked an item up. Only has to outlast a claim that was already on its way. */
    private static final long REMEMBER_TAKEN_NANOS = 10_000_000_000L;

    /** How long a player is denied an item after a claim on it could not be honoured. */
    private static final long REFUSAL_NANOS = 400_000_000L;

    private static final double NANOS_PER_SECOND = 1e9;
    private static final long NANOS_PER_MILLI = 1_000_000L;

    /** @param reservedFor the only player allowed to pick it up, or null for anyone */
    public record Item(
            int entityId,
            Object dimension,
            double x,
            double y,
            double z,
            long pickableAtNanos,
            @Nullable UUID reservedFor) {}

    public record PlayerSpot(Object dimension, double x, double y, double z) {}

    public record Decision(ClaimStatus status, int retryAfterMillis) {
        static final Decision GRANTED = new Decision(ClaimStatus.GRANTED, 0);
        static final Decision DENIED = new Decision(ClaimStatus.DENIED, 0);
        static final Decision ALREADY_TAKEN = new Decision(ClaimStatus.COMMITTED, 0);
    }

    /** @param gone items that left the world after this copy was made */
    private record Snapshot(Map<Integer, Item> items, Map<UUID, PlayerSpot> players, long takenAtNanos, Set<Integer> gone) {
        Snapshot(Map<Integer, Item> items, Map<UUID, PlayerSpot> players, long takenAtNanos) {
            this(items, players, takenAtNanos, ConcurrentHashMap.newKeySet());
        }

        boolean has(int entityId) {
            return this.items.containsKey(entityId) && !this.gone.contains(entityId);
        }
    }

    private record Refusal(int entityId, UUID player) {}

    private record Taken(UUID player, long atNanos) {}

    private final ConcurrentHashMap<Integer, UUID> holders = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Refusal, Long> refused = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Integer, Taken> taken = new ConcurrentHashMap<>();

    private volatile Snapshot snapshot = new Snapshot(Map.of(), Map.of(), 0L);

    /** Server thread. The maps must not be changed afterwards. */
    public void publish(Map<Integer, Item> items, Map<UUID, PlayerSpot> players, long nowNanos) {
        this.snapshot = new Snapshot(items, players, nowNanos);

        this.refused.values().removeIf(refusedAtNanos -> nowNanos - refusedAtNanos >= REFUSAL_NANOS);
        this.taken.values().removeIf(pickup -> nowNanos - pickup.atNanos() > REMEMBER_TAKEN_NANOS);
    }

    /**
     * Any thread. Only {@link ClaimStatus#GRANTED} reserves anything. {@link ClaimStatus#COMMITTED} means the player
     * already picked the item up without a claim.
     */
    public Decision claim(UUID player, int entityId, long nowNanos) {
        Snapshot current = this.snapshot;

        if (!this.isAvailable(current, entityId)) {
            return this.decideUnavailable(player, entityId);
        }

        Item item = current.items().get(entityId);
        PlayerSpot spot = current.players().get(player);

        if (spot == null || !item.dimension().equals(spot.dimension())) {
            return Decision.DENIED;
        }

        if (item.reservedFor() != null && !item.reservedFor().equals(player)) {
            return Decision.DENIED;
        }

        long waitNanos = item.pickableAtNanos() - nowNanos;

        if (waitNanos > 0) {
            return tooEarly(waitNanos);
        }

        long snapshotAgeNanos = nowNanos - current.takenAtNanos();

        if (isOutOfReach(item, spot, snapshotAgeNanos)) {
            return Decision.DENIED;
        }

        if (this.wasJustRefused(entityId, player, nowNanos)) {
            return Decision.DENIED;
        }

        return this.reserve(player, entityId);
    }

    private Decision reserve(UUID player, int entityId) {
        UUID currentHolder = this.holders.putIfAbsent(entityId, player);

        if (currentHolder != null) {
            return Decision.DENIED;
        }

        // The last holder may have taken the item and released it since the first check. Items are marked as gone
        // before they are released, so looking again now, at the latest snapshot, is certain to notice.
        if (!this.isAvailable(this.snapshot, entityId)) {
            this.release(entityId, player);
            return this.decideUnavailable(player, entityId);
        }

        return Decision.GRANTED;
    }

    private boolean isAvailable(Snapshot current, int entityId) {
        return current.has(entityId) && !this.taken.containsKey(entityId);
    }

    private Decision decideUnavailable(UUID player, int entityId) {
        return player.equals(this.takenBy(entityId)) ? Decision.ALREADY_TAKEN : Decision.DENIED;
    }

    private static Decision tooEarly(long waitNanos) {
        // Rounded up, so that the player does not come back a moment too soon.
        long waitMillis = waitNanos / NANOS_PER_MILLI + 1;

        return new Decision(ClaimStatus.TOO_EARLY, (int) Math.min(Integer.MAX_VALUE, waitMillis));
    }

    private static boolean isOutOfReach(Item item, PlayerSpot spot, long snapshotAgeNanos) {
        double staleSeconds = Math.max(0L, snapshotAgeNanos) / NANOS_PER_SECOND;
        double reach = Math.min(MAX_REACH, BASE_REACH + BLOCKS_PER_SECOND * staleSeconds);

        double offsetX = item.x() - spot.x();
        double offsetY = item.y() - spot.y();
        double offsetZ = item.z() - spot.z();
        double distanceSquared = offsetX * offsetX + offsetY * offsetY + offsetZ * offsetZ;

        return distanceSquared > reach * reach;
    }

    private boolean wasJustRefused(int entityId, UUID player, long nowNanos) {
        Long refusedAtNanos = this.refused.get(new Refusal(entityId, player));

        return refusedAtNanos != null && nowNanos - refusedAtNanos < REFUSAL_NANOS;
    }

    /** Any thread. */
    @Nullable
    public UUID holder(int entityId) {
        return this.holders.get(entityId);
    }

    /** Server thread, once the item has been handed over or refused. Does nothing if someone else holds it. */
    public void release(int entityId, UUID player) {
        this.holders.remove(entityId, player);
    }

    /** Server thread, when a claim could not be honoured. Stops the player from reserving an item forever. */
    public void refuse(int entityId, UUID player, long nowNanos) {
        this.refused.put(new Refusal(entityId, player), nowNanos);
    }

    /** Server thread, when a player has picked up all of an item, with or without a claim. */
    public void markTaken(int entityId, UUID player, long nowNanos) {
        this.taken.put(entityId, new Taken(player, nowNanos));
    }

    /** Server thread, when an item leaves the world for any reason. */
    public void markGone(int entityId) {
        this.snapshot.gone().add(entityId);
    }

    /** Any thread. Who recently picked up all of this item, if anyone. */
    @Nullable
    public UUID takenBy(int entityId) {
        Taken pickup = this.taken.get(entityId);

        return pickup == null ? null : pickup.player();
    }

    /** Server thread. Forgets everything, and refuses every claim until the next {@link #publish}. */
    public void clear() {
        // The snapshot goes first, so that a claim being decided right now notices and lets go.
        this.snapshot = new Snapshot(Map.of(), Map.of(), 0L);

        this.holders.clear();
        this.taken.clear();
        this.refused.clear();
    }
}
