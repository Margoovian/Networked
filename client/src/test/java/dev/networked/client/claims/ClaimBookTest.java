package dev.networked.client.claims;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import org.junit.jupiter.api.Test;

/** When an item may be claimed, shown early and claimed again. */
class ClaimBookTest {
    /** The entity id of the item that is claimed. */
    private static final int ITEM = 7;

    private final ClaimBook book = new ClaimBook();

    @Test
    void predictsOnlySettledUncontestedItems() {
        assertTrue(ClaimBook.predictAtOnce(40, 8.01, false));
        assertFalse(ClaimBook.predictAtOnce(39, 100, false));
        assertFalse(ClaimBook.predictAtOnce(40, 8.0, false));
        assertFalse(ClaimBook.predictAtOnce(40, 100, true));
    }

    @Test
    void oneClaimPerItemAndUnknownAnswersMatchNothing() {
        ClaimBook.Claim claim = this.book.open(ITEM, 0);
        assertFalse(this.book.mayClaim(ITEM, 0));
        assertTrue(this.book.mayClaim(ITEM + 1, 0));

        assertSame(claim, this.book.find(claim.id, ITEM));
        assertNull(this.book.find(claim.id, ITEM + 1));
        assertNull(this.book.find(claim.id + 1, ITEM));

        this.book.failed(claim, 0, 0);
        assertNull(this.book.find(claim.id, ITEM));
        assertNotEquals(claim.id, new ClaimBook().open(ITEM, 0).id);
    }

    @Test
    void backsOffLongerAfterEachFailure() {
        long now = 0;

        for (long wait : new long[] {500, 1_000, 2_000, 4_000, 8_000, 8_000}) {
            this.book.failed(this.book.open(ITEM, now), now, 0);
            assertTrue(this.book.failedBefore(ITEM));
            assertFalse(this.book.mayClaim(ITEM, now + wait - 1));

            now += wait;
            assertTrue(this.book.mayClaim(ITEM, now));
        }

        this.book.forgetGone(entityId -> false);
        assertFalse(this.book.failedBefore(ITEM));
    }

    @Test
    void waitsAsLongAsTheServerAsks() {
        this.book.failed(this.book.open(ITEM, 0), 0, 1_234);
        assertFalse(this.book.mayClaim(ITEM, 1_233));
        assertTrue(this.book.mayClaim(ITEM, 1_234));
    }

    @Test
    void timeoutIsLongerOnceGranted() {
        ClaimBook.Claim claim = this.book.open(ITEM, 0);
        assertEquals(List.of(), this.book.overdue(2_999));
        assertEquals(List.of(claim), this.book.overdue(3_000));

        this.book.granted(claim, 1_000);
        assertEquals(List.of(), this.book.overdue(10_999));
        assertEquals(List.of(claim), this.book.overdue(11_000));
    }

    @Test
    void commitIsNotAFailure() {
        this.book.committed(this.book.open(ITEM, 0), 0);
        assertFalse(this.book.failedBefore(ITEM));
        assertFalse(this.book.mayClaim(ITEM, 249));
        assertTrue(this.book.mayClaim(ITEM, 250));
    }
}
