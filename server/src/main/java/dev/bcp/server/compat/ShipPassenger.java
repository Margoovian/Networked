package dev.bcp.server.compat;

/** Implemented by players if Sable is loaded. */
public interface ShipPassenger {
    /** The player's position fits the ship's present place, so the ship's last move must not be added to it. */
    void bcp$isInPlace();
}
