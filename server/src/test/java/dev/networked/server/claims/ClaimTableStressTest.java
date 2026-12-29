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

    private record Grant(int item, UUID player) {}

    private final ClaimTable table = new ClaimTable();
    /** Who believes they hold what. Kept separately from the table, so that the table cannot vouch for itself. */
    private final Map<Integer, UUID> believed = new ConcurrentHashMap<>();
    private final Queue<Grant> commits = new ConcurrentLinkedQueue<>();
    private final Queue<String> violations = new ConcurrentLinkedQueue<>();
    private volatile int newestItem;
    private volatile boolean running = true;

    @Test
    void neverTwoHoldersAndNeverAGrantForATakenItem() throws InterruptedException {
        Map<UUID, PlayerSpot> players = new HashMap<>();
        List<Thread> threads = new ArrayList<>();
        for (int i = 0; i < PLAYERS; i++) {
            UUID player = UUID.randomUUID();
            players.put(player, new PlayerSpot("overworld", 0, 0, 0));
            threads.add(Thread.ofPlatform().start(() -> this.claimUntilStopped(player)));
        }

        Set<Integer> world = new HashSet<>();
        Set<Integer> handedOver = new HashSet<>();
        int refused = 0;
        long end = System.nanoTime() + RUN_NANOS;
        while (System.nanoTime() - end < 0) {
            while (world.size() < ITEMS_AT_ONCE) {
                world.add(++this.newestItem);
            }
            long now = System.nanoTime();
            Map<Integer, Item> items = new HashMap<>();
            world.forEach(id -> items.put(id, new Item(id, "overworld", 0, 0, 0, now, null)));
            this.table.publish(items, players, now);

            // Several rounds per copy of the world, so that most claims are made against an outdated one.
            for (int round = 0; round < 20; round++) {
                for (Grant grant; (grant = this.commits.poll()) != null; ) {
                    if (!grant.player().equals(this.table.holder(grant.item()))) {
                        this.violations.add("Lost its reservation: " + grant);
                    }
                    if (handedOver.contains(grant.item())) {
                        this.violations.add("Granted after it was taken: " + grant);
                    }
                    if (ThreadLocalRandom.current().nextInt(4) == 0) {
                        refused++;
                    } else if (world.remove(grant.item())) {
                        handedOver.add(grant.item());
                        if (ThreadLocalRandom.current().nextBoolean()) {
                            this.table.markTaken(grant.item(), grant.player(), System.nanoTime());
                        }
                        this.table.markGone(grant.item());
                    }
                    this.believed.remove(grant.item());
                    this.table.release(grant.item(), grant.player());
                }
                Thread.onSpinWait();
            }
        }

        this.running = false;
        for (Thread thread : threads) {
            thread.join(5_000);
        }
        for (Grant grant; (grant = this.commits.poll()) != null; ) {
            this.table.release(grant.item(), grant.player());
        }
        for (int id = 1; id <= this.newestItem; id++) {
            assertNull(this.table.holder(id), "Leaked reservation");
        }
        assertEquals(List.of(), List.copyOf(this.violations).stream().limit(5).toList());
        System.out.println("Stress: " + handedOver.size() + " items handed over, " + refused + " grants refused");
        assertTrue(handedOver.size() > 1_000 && refused > 100, "Too little contention to prove anything");
    }

    private void claimUntilStopped(UUID player) {
        while (this.running) {
            int item = this.newestItem - ThreadLocalRandom.current().nextInt(ITEMS_AT_ONCE * 2);
            if (this.table.claim(player, item, System.nanoTime()).status() == ClaimStatus.GRANTED) {
                UUID other = this.believed.putIfAbsent(item, player);
                if (other != null) {
                    this.violations.add("Item " + item + " granted to " + player + " while held by " + other);
                }
                this.commits.add(new Grant(item, player));
            }
        }
    }
}
