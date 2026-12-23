package mcb.gather;

import mcb.game.GameClock;

/** The rules of a run that last a stretch of game time ({@link GameClock}), kept apart from the client so they can be
 *  tested. They take the clock itself, never a "now", so no wall time gets in. */
public final class GameTimers {
    private GameTimers() { }

    /** How long a look into the base's containers counts as current (Storage.recent). */
    public static final class Survey {
        static final long FRESH_MS = 5 * 60_000;
        private final GameClock clock;
        private final long at;

        public Survey(GameClock clock) { this.clock = clock; at = clock.ms(); }

        public boolean fresh() { return clock.ms() - at <= FRESH_MS; }
    }

    /** How often the run walked away from lava or fire: the count starts again 10 minutes after its first
     *  (GatherRun.hazardTick stops the run at the seventh). */
    public static final class Flee {
        static final long WINDOW_MS = 600_000;
        private final GameClock clock;
        private long first;
        private int n;

        public Flee(GameClock clock) { this.clock = clock; }

        /** Once more: how many times now. */
        public int again() {
            long now = clock.ms();
            if (now - first > WINDOW_MS) { first = now; n = 0; }
            return ++n;
        }
    }

    /** Whether to stop waiting for a tree search: 90 s of ticks and 90 s of wall time, since the search loads chunks for
     *  up to a minute of wall time whatever the tick rate (4 % of 1634 searches took over 18 s, the longest 52 s). */
    public static boolean scanTooLong(int ticks, long wallNanos) { return ticks > 20 * 90 && wallNanos > 90_000_000_000L; }

    /** A tree search costs a gather step the wall time it took, in ticks at 20 a second: how many of the ticks waited for
     *  it ran beyond that. {@code gameMs} and {@code wallNanos}: the search by the game clock (read first) and by the wall
     *  clock. They are the same outside step mode, so this is 0 there. */
    public static int scanCredit(int ticks, long gameMs, long wallNanos) {
        return (int) (Math.max(0, Math.min(ticks * 50L, gameMs) - wallNanos / 1_000_000) / 50);
    }
}
