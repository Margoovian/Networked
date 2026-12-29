package dev.networked.client.mining;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

/** How long predicted actions are held. */
class ActionLedgerTest {
    private final ActionLedger ledger = new ActionLedger();

    @Test
    void holdsUntilSettled() {
        this.ledger.hold(7, 1000);
        assertTrue(this.ledger.isPending(7));

        assertTrue(this.ledger.settle(7));
        assertFalse(this.ledger.isPending(7));
        assertFalse(this.ledger.settle(7));
    }

    @Test
    void expiresOnlyOverdueActions() {
        this.ledger.hold(1, 1000);
        this.ledger.hold(2, 2000);

        assertFalse(this.ledger.expire(999));
        assertTrue(this.ledger.expire(1000));
        assertFalse(this.ledger.isPending(1));
        assertTrue(this.ledger.isPending(2));
    }
}
