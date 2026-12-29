package dev.networked.server.claims;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import dev.networked.common.protocol.ClaimStatus;
import dev.networked.server.claims.ClaimTable.Decision;
import dev.networked.server.claims.ClaimTable.Item;
import dev.networked.server.claims.ClaimTable.PlayerSpot;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Checks the rules of {@link ClaimTable} one at a time, with Alice, Bob and a single item. */
class ClaimTableTest {
    private static final long MILLISECOND = 1_000_000L;
    /** Just before the overflow, because nanoTime may overflow while the server runs. */
    private static final long NOW = Long.MAX_VALUE - 5 * MILLISECOND;

    private static final UUID ALICE = UUID.randomUUID();
    private static final UUID BOB = UUID.randomUUID();
    private static final int ITEM = 7;

    private final ClaimTable table = new ClaimTable();

    @Test
    void firstClaimWinsUntilReleased() {
        this.publish(item(0, NOW, null));
        assertEquals(ClaimStatus.GRANTED, this.claim(ALICE));
        assertEquals(ClaimStatus.DENIED, this.claim(BOB));
        assertEquals(ClaimStatus.DENIED, this.claim(ALICE));

        // Not Bob's to release
        this.table.release(ITEM, BOB);
        assertEquals(ALICE, this.table.holder(ITEM));

        this.table.release(ITEM, ALICE);
        assertEquals(ClaimStatus.GRANTED, this.claim(BOB));
    }

    @Test
    void refusesWhatThePlayerMayNotHave() {
        // Nothing published yet
        assertEquals(ClaimStatus.DENIED, this.claim(ALICE));

        this.publish(item(0, NOW, BOB));
        assertEquals(ClaimStatus.DENIED, this.claim(ALICE));
        assertEquals(ClaimStatus.DENIED, this.claim(UUID.randomUUID()));

        this.publish(new Item(ITEM, "nether", 0, 0, 0, NOW, null));
        assertEquals(ClaimStatus.DENIED, this.claim(ALICE));
        assertNull(this.table.holder(ITEM));
    }

    @Test
    void saysHowLongToWait() {
        long pickableAt = NOW + 300 * MILLISECOND;
        this.publish(item(0, pickableAt, null));

        assertEquals(new Decision(ClaimStatus.TOO_EARLY, 301), this.table.claim(ALICE, ITEM, NOW));
        assertEquals(ClaimStatus.GRANTED, this.table.claim(ALICE, ITEM, pickableAt).status());
    }

    @Test
    void reachGrowsWithTheAgeOfTheCopy() {
        this.publish(item(4, NOW, null));
        assertEquals(ClaimStatus.DENIED, this.claim(ALICE));
        assertEquals(ClaimStatus.GRANTED, this.table.claim(ALICE, ITEM, NOW + 200 * MILLISECOND).status());

        this.publish(item(9, NOW, null));
        this.table.release(ITEM, ALICE);
        assertEquals(ClaimStatus.DENIED, this.table.claim(ALICE, ITEM, NOW + 60_000 * MILLISECOND).status());
    }

    @Test
    void goneItemsAreNotGrantedFromAnOldCopy() {
        this.publish(item(0, NOW, null));
        this.table.markGone(ITEM);

        assertEquals(ClaimStatus.DENIED, this.claim(ALICE));
        assertNull(this.table.holder(ITEM));
    }

    @Test
    void whoeverTookItIsToldSo() {
        this.publish(item(0, NOW, null));
        this.table.markTaken(ITEM, ALICE, NOW);
        assertEquals(ClaimStatus.COMMITTED, this.claim(ALICE));
        assertEquals(ClaimStatus.DENIED, this.claim(BOB));

        this.table.publish(Map.of(), Map.of(), NOW + 5_000 * MILLISECOND);
        assertEquals(ClaimStatus.COMMITTED, this.claim(ALICE));

        this.table.publish(Map.of(), Map.of(), NOW + 11_000 * MILLISECOND);
        assertEquals(ClaimStatus.DENIED, this.claim(ALICE));
        assertNull(this.table.holder(ITEM));
    }

    @Test
    void clearForgetsEverything() {
        this.publish(item(0, NOW, null));
        this.claim(ALICE);
        this.table.clear();

        assertNull(this.table.holder(ITEM));
        assertEquals(ClaimStatus.DENIED, this.claim(BOB));
    }

    private ClaimStatus claim(UUID player) {
        return this.table.claim(player, ITEM, NOW).status();
    }

    private void publish(Item item) {
        PlayerSpot spot = new PlayerSpot("overworld", 0, 0, 0);
        this.table.publish(Map.of(ITEM, item), Map.of(ALICE, spot, BOB, spot), NOW);
    }

    private static Item item(double x, long pickableAt, UUID reservedFor) {
        return new Item(ITEM, "overworld", x, 0, 0, pickableAt, reservedFor);
    }
}
