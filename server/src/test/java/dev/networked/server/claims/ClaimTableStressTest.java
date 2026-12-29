package dev.networked.server.claims;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.networked.common.protocol.ClaimStatus;
import dev.networked.server.claims.ClaimTable.Item;
import dev.networked.server.claims.ClaimTable.PlayerSpot;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.Test;

/** Many network threads fight over the same items while this thread plays the server. */
class ClaimTableStressTest {
    private static final int PLAYERS = 12;
    private static final int ITEMS_AT_ONCE = 6;
    private static final long RUN_NANOS = 3_000_000_000L;
    /** Several rounds per copy of the world, so that most claims are made against an outdated one. */
    private static final int ROUNDS_PER_COPY = 20;
    private static final long STOP_TIMEOUT_MILLIS = 5_000;
    private static final int VIOLATIONS_SHOWN = 5;

    private record Grant(int item, UUID player) {}

    private final ClaimTable table = new ClaimTable();

    /** Who believes they hold what. Kept separately from the table, so that the table cannot vouch for itself. */
    private final Map<Integer, UUID> believed = new ConcurrentHashMap<>();
    private final Queue<Grant> commits = new ConcurrentLinkedQueue<>();
    private final Queue<String> violations = new ConcurrentLinkedQueue<>();
    private volatile int newestItem;
    private volatile boolean running = true;

    // The real world. Only the thread that plays the server touches it.
    private final Set<Integer> world = new HashSet<>();
    private final Set<Integer> handedOver = new HashSet<>();
    private int refused;

    @Test
    void neverTwoHoldersAndNeverAGrantForATakenItem() throws InterruptedException {
        Map<UUID, PlayerSpot> players = new HashMap<>();
        List<Thread> threads = new ArrayList<>();

        for (int i = 0; i < PLAYERS; i++) {
            UUID player = UUID.randomUUID();
            players.put(player, new PlayerSpot("overworld", 0, 0, 0));
            threads.add(startThread(() -> this.claimUntilStopped(player)));
        }

        this.playServer(players);
        this.running = false;

        for (Thread thread : threads) {
            thread.join(STOP_TIMEOUT_MILLIS);
        }

        this.releaseRemainingGrants();

        for (int id = 1; id <= this.newestItem; id++) {
            assertNull(this.table.holder(id), "Leaked reservation");
        }

        assertEquals(List.of(), List.copyOf(this.violations).stream().limit(VIOLATIONS_SHOWN).toList());
        System.out.println("Stress: " + this.handedOver.size() + " items handed over, " + this.refused + " grants refused");
        assertTrue(this.handedOver.size() > 1_000 && this.refused > 100, "Too little contention to prove anything");
    }

    private static Thread startThread(Runnable work) {
        Thread thread = new Thread(work);
        thread.start();

        return thread;
    }

    private void playServer(Map<UUID, PlayerSpot> players) {
        long end = System.nanoTime() + RUN_NANOS;

        while (System.nanoTime() - end < 0) {
            this.refillWorld();
            this.publishWorld(players);

            for (int round = 0; round < ROUNDS_PER_COPY; round++) {
                this.commitGrants();
                Thread.onSpinWait();
            }
        }
    }

    private void refillWorld() {
        while (this.world.size() < ITEMS_AT_ONCE) {
            int newItem = this.newestItem + 1;
            this.newestItem = newItem;
            this.world.add(newItem);
        }
    }

    private void publishWorld(Map<UUID, PlayerSpot> players) {
        long now = System.nanoTime();
        Map<Integer, Item> items = new HashMap<>();
        this.world.forEach(id -> items.put(id, new Item(id, "overworld", 0, 0, 0, now, null)));
        this.table.publish(items, players, now);
    }

    private void commitGrants() {
        Grant grant = this.commits.poll();

        while (grant != null) {
            this.commit(grant);
            grant = this.commits.poll();
        }
    }

    private void commit(Grant grant) {
        if (!grant.player().equals(this.table.holder(grant.item()))) {
            this.violations.add("Lost its reservation: " + grant);
        }

        if (this.handedOver.contains(grant.item())) {
            this.violations.add("Granted after it was taken: " + grant);
        }

        this.handOverOrRefuse(grant);
        this.believed.remove(grant.item());
        this.table.release(grant.item(), grant.player());
    }

    private void handOverOrRefuse(Grant grant) {
        boolean refuse = ThreadLocalRandom.current().nextInt(4) == 0;

        if (refuse) {
            this.refused++;
        } else if (this.world.remove(grant.item())) {
            this.handedOver.add(grant.item());

            if (ThreadLocalRandom.current().nextBoolean()) {
                this.table.markTaken(grant.item(), grant.player(), System.nanoTime());
            }

            this.table.markGone(grant.item());
        }
    }

    private void releaseRemainingGrants() {
        Grant grant = this.commits.poll();

        while (grant != null) {
            this.table.release(grant.item(), grant.player());
            grant = this.commits.poll();
        }
    }

    private void claimUntilStopped(UUID player) {
        while (this.running) {
            // Reaches back further than the items in the world, so that some claims are for items already taken.
            int item = this.newestItem - ThreadLocalRandom.current().nextInt(ITEMS_AT_ONCE * 2);
            ClaimStatus status = this.table.claim(player, item, System.nanoTime()).status();

            if (status == ClaimStatus.GRANTED) {
                UUID other = this.believed.putIfAbsent(item, player);

                if (other != null) {
                    this.violations.add("Item " + item + " granted to " + player + " while held by " + other);
                }

                this.commits.add(new Grant(item, player));
            }
        }
    }
}
