package dev.networked.server.lane;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Checks when {@link Sight} looks for entities, on fast and on slow servers. */
class SightTest {
    private final Sight sight = new Sight();

    @Test
    void healthyServerLooksAfterEveryMove() {
        for (int tick = 0; tick < 100; tick++) {
            assertTrue(this.sight.onMove(1));
            assertFalse(this.sight.onTick());
        }
    }

    @Test
    void slowServerLooksOncePerTick() {
        int looks = 0;

        for (int tick = 0; tick < 100; tick++) {
            for (int packet = 0; packet < 10; packet++) {
                if (this.sight.onMove(1)) {
                    looks++;
                }
            }

            if (this.sight.onTick()) {
                looks++;
            }
        }

        assertEquals(101, looks);
    }

    @Test
    void theLastMoveIsNeverForgotten() {
        assertTrue(this.sight.onMove(1));
        assertFalse(this.sight.onMove(1));

        assertTrue(this.sight.onTick());
        assertFalse(this.sight.onTick());

        assertTrue(this.sight.onMove(1));
    }

    @Test
    void newSectionsAreNotPutOff() {
        assertTrue(this.sight.onMove(1));
        assertFalse(this.sight.onMove(1));

        assertTrue(this.sight.onMove(2));
        assertFalse(this.sight.onTick());
    }
}
