package mcb.gather;

/**
 * Whether the client may tick while the bot waits for work done off the client thread (step mode, mcbc.StepHold): one
 * tick per 50 ms of wall time then, as at 20 ticks a second, so the work costs the game time it costs at 1x; any time
 * otherwise. It only slows the ticks, never stops them, and a job that does not end stops counting after its limit.
 * One thread only.
 */
public final class StepPace {
    static final long TICK_MS = 50;
    /** Ticks a late frame may make up at once, as the game's own limit of ticks a frame. */
    static final long CATCH_UP = 10;

    private boolean slow;
    private long since, used;
    private Object job;
    private long jobSince;

    /** Asked right before a tick: true = tick now (counted), false = not yet. {@code waiting}: such work is under way. */
    public boolean mayTick(boolean waiting, long nowMs) {
        if (!waiting) { slow = false; return true; }
        if (!slow) { slow = true; since = nowMs; used = 0; }
        long due = (nowMs - since) / TICK_MS;
        if (due <= used) return false;
        used = Math.max(used + 1, due - CATCH_UP + 1);
        return true;
    }

    /** Whether the client has a chunk. */
    public interface Chunks { boolean has(int x, int z); }

    /** Whether a chunk within {@code r} of the player's is missing. */
    public static boolean gap(Chunks c, int x, int z, int r) {
        for (int dx = -r; dx <= r; dx++) for (int dz = -r; dz <= r; dz++) if (!c.has(x + dx, z + dz)) return true;
        return false;
    }

    /** How near a missing chunk counts, for a view distance: 5 chunks, more than the 2-3 at which Baritone plans the next
     *  piece of its path (150 ticks of walking before the end), and less than the view, whose rim is still loading at 1x too. */
    public static int near(int view) { return Math.max(1, Math.min(5, view - 1)); }

    /** Whether this job (null = none; told apart by identity) still counts: for {@code limitMs} after it was first seen. */
    public boolean counts(Object now, long nowMs, long limitMs) {
        if (now != job) { job = now; jobSince = nowMs; }
        return now != null && nowMs - jobSince < limitMs;
    }
}
