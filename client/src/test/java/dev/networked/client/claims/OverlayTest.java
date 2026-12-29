package dev.networked.client.claims;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Where predicted items go, and what is taken back when a prediction ends. */
class OverlayTest {
    private final TestSlots slots = new TestSlots();
    private final Overlay<Character> overlay = new Overlay<>(this.slots);

    @BeforeEach
    void connect() {
        this.slots.overlay = this.overlay;
    }

    @Test
    void picksSlotsLikeVanilla() {
        this.slots.selected = 3;
        this.slots.set(3, 'a', 6);
        this.slots.set(Overlay.OFFHAND, 'a', 7);
        this.slots.set(1, 'a', 7);

        assertEquals(12, this.overlay.add(1, 'a', 12));
        assertEquals("0=8a 1=8a 3=8a 40=8a ", this.slots.toString());

        assertEquals(2, this.overlay.add(2, 'B', 2));
        assertEquals("0=8a 1=8a 2=1B 3=8a 4=1B 40=8a ", this.slots.toString());

        this.overlay.remove(1);
        this.overlay.remove(2);
        assertEquals("1=7a 3=6a 40=7a ", this.slots.toString());
    }

    @Test
    void addsOnlyWhatFits() {
        this.slots.fill('x', 0, 36);
        assertFalse(this.overlay.fits('a'));
        assertEquals(0, this.overlay.add(1, 'a', 3));

        this.slots.set(5, 'a', 6);
        assertTrue(this.overlay.fits('a'));
        assertEquals(2, this.overlay.add(1, 'a', 3));
    }

    /** Only a broken or hostile server sends such an item. It used to freeze the game. */
    @Test
    void itemWithoutAStackSizeFitsNowhere() {
        assertFalse(this.overlay.fits('0'));

        int added = assertTimeoutPreemptively(Duration.ofSeconds(5), () -> this.overlay.add(1, '0', 3));
        assertEquals(0, added);
        assertEquals("", this.slots.toString());
    }

    @Test
    void serverUpdateKeepsServerContents() {
        this.overlay.add(1, 'a', 5);
        this.slots.set(0, 'a', 3);
        assertEquals(0, this.overlay.total());

        this.overlay.remove(1);
        assertEquals("0=3a ", this.slots.toString());
    }

    @Test
    void removesGhostWhenServerChoseAnotherSlot() {
        this.overlay.add(1, 'a', 5);
        this.slots.set(9, 'a', 5);
        this.overlay.remove(1);
        assertEquals("9=5a ", this.slots.toString());
    }

    @Test
    void claimsSharingASlotEndSeparately() {
        this.slots.set(0, 'a', 1);
        this.overlay.add(1, 'a', 2);
        this.overlay.add(2, 'a', 3);

        this.overlay.remove(1);
        assertEquals("0=4a ", this.slots.toString());
        assertEquals(3, this.overlay.total());
    }

    @Test
    void spentItemsAreNotTakenBackFromLaterOnes() {
        this.overlay.add(1, 'a', 2);
        this.slots.remove(0, 2);
        this.overlay.trim();

        this.slots.counts[0] = 2;
        this.overlay.remove(1);
        assertEquals("0=2a ", this.slots.toString());
    }

    @Test
    void replacedByAnotherItem() {
        this.overlay.add(1, 'a', 2);
        this.slots.items[0] = 'b';
        this.overlay.remove(1);
        assertEquals("0=2b ", this.slots.toString());
    }

    @Test
    void clickEndsOnlyTheSlotsItChanged() {
        this.overlay.add(1, 'a', 4);
        this.overlay.add(2, 'b', 4);

        assertFalse(this.overlay.click(() -> {}));
        assertTrue(this.overlay.click(() -> this.slots.moveHalf(0, 9)));
        assertEquals(4, this.overlay.total());

        this.overlay.remove(1);
        this.overlay.remove(2);
        assertEquals("0=2a 9=2a ", this.slots.toString());
    }
}
