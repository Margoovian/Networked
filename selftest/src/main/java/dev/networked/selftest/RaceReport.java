package dev.networked.selftest;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * What one player saw in one round. Times are from {@link RaceProcess#now()}, and 0 means "never".
 *
 * @param touchedAt when the item was first within reach
 * @param shownAt   when the item first appeared in the inventory
 * @param settledAt when the player last changed between "waiting", "I have it" and "it is gone"
 * @param takenBack how often an item disappeared from the inventory again
 * @param mostSeen  the highest number of items ever shown in the inventory
 * @param endCount  the number of items shown at the end
 */
record RaceReport(long touchedAt, long shownAt, long settledAt, int takenBack, int mostSeen, int endCount) {
    private static Path file(String player, int itemId) {
        return RaceProcess.DIRECTORY.resolve(player + "-" + itemId + ".txt");
    }

    /** The move makes the file appear complete, so the reader never sees half of it. */
    void send(String player, int itemId) throws IOException {
        Path unfinished = RaceProcess.DIRECTORY.resolve(player + ".tmp");
        String times = this.touchedAt + " " + this.shownAt + " " + this.settledAt;
        String counts = this.takenBack + " " + this.mostSeen + " " + this.endCount;

        Files.createDirectories(RaceProcess.DIRECTORY);
        Files.writeString(unfinished, times + " " + counts);
        Files.move(unfinished, file(player, itemId), StandardCopyOption.ATOMIC_MOVE);
    }

    static boolean exists(String player, int itemId) {
        return Files.exists(file(player, itemId));
    }

    static RaceReport receive(String player, int itemId) throws IOException {
        String[] parts = Files.readString(file(player, itemId)).split(" ");

        long touchedAt = Long.parseLong(parts[0]);
        long shownAt = Long.parseLong(parts[1]);
        long settledAt = Long.parseLong(parts[2]);
        int takenBack = Integer.parseInt(parts[3]);
        int mostSeen = Integer.parseInt(parts[4]);
        int endCount = Integer.parseInt(parts[5]);

        return new RaceReport(touchedAt, shownAt, settledAt, takenBack, mostSeen, endCount);
    }
}
