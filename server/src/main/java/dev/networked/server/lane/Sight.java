package dev.networked.server.lane;

/**
 * Decides when to look for entities that came into a player's view.
 *
 * <p>Vanilla compares the player with every entity in the world after each movement packet. Clients send 20 of those per
 * second however slow the server is, so the slower it gets, the more of its time goes there. Once per tick is enough, as
 * on a fast server. Entering another section is never put off, because that also loads chunks.
 */
public final class Sight {
    private boolean checkedThisTick;
    private boolean putOff;
    private long section;

    /** Returns whether to look now. Otherwise {@link #onTick} says so later. */
    public boolean onMove(long section) {
        if (this.checkedThisTick && section == this.section) {
            this.putOff = true;
            return false;
        }

        this.section = section;
        this.checkedThisTick = true;
        this.putOff = false;

        return true;
    }

    /** Called once per server tick. Returns whether to look now. */
    public boolean onTick() {
        boolean now = this.putOff;
        this.checkedThisTick = now;
        this.putOff = false;

        return now;
    }
}
