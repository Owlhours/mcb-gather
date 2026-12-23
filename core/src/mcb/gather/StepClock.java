package mcb.gather;

/**
 * Keeps the client's and the integrated server's ticks in step at a raised /tick rate (mcbc.ClientRate has the game's
 * side of it). Both threads ask before each tick whether to skip it. The client's fields are written by the client thread
 * only and are volatile; the server reads them. A stale read makes either side skip one tick too many, never one too few.
 */
public final class StepClock {
    /** Without step: a client further behind than this is moved up to it, those ticks are lost (vanilla drops ticks past
     *  10 a frame too). With step the server waits, so a client can be lead + 1 behind and loses nothing. */
    static final int KEEP = 10;
    /** The client thread has not come by for this long: it is stuck or gone, the server goes on without it. Longer than
     *  anything the client thread does by itself (the bot's turn may take 8 s, a garbage collection some seconds). */
    public static final long STUCK_NANOS = 60_000_000_000L;

    private final boolean step;
    private final int lead;
    private final long waitNanos;
    private final int keep;
    private volatile long base;               // server tick count - client ticks, when level
    private volatile long ticks, alive;       // the client's: never go back
    private volatile long done;               // lockstep: the server's tick count when its last tick was over
    private volatile StepStats stats;

    /** {@code step}: the server waits too, while more than {@code lead} ticks ahead of a client whose thread came by in the
     *  last {@code waitNanos} (ticked, skipped a tick, or was paused). */
    public StepClock(boolean step, int lead, long waitNanos, long now) {
        this.step = step; this.lead = Math.max(0, lead); this.waitNanos = waitNanos;
        keep = step ? this.lead + 1 : KEEP;
        alive = now;
        stats = new StepStats(now);
    }

    public StepStats stats() { return stats; }
    /** Any thread: counts from 0 again (a run begins). A tick under way may still count for the old ones. */
    public void resetStats(long now) { stats = new StepStats(now); }
    public long ticks() { return ticks; }

    // ---- client thread

    /** The client is in a (new) world: it and that server are level now. */
    public void join(long serverTicks) { base = serverTicks - ticks; done = serverTicks; }

    /** The client thread comes by without a tick to count (the game is paused). */
    public void alive(long now) { alive = now; }

    public void frame() { stats.frame(); }

    /** Whether the client is a tick ahead of a server at {@code serverTicks}: {@link #clientTick} would skip. */
    public boolean ahead(long serverTicks) { return serverTicks - base - ticks <= -1; }

    /** Before a client tick: true = tick, false = skip it (the client is a tick ahead of the server). */
    public boolean clientTick(long serverTicks, long now) {
        alive = now;
        StepStats st = stats;
        long behind = serverTicks - base - ticks;
        if (behind <= -1) { st.cSkips++; return false; }
        if (behind > keep) { st.rebases++; st.lost += behind - keep; base = serverTicks - ticks - keep; }
        st.clientTick(behind, now);
        ticks++;
        return true;
    }

    // ---- lockstep (the client waits for a server tick to be OVER, not begun: what it sent is there to handle)

    /** Server thread: no tick is under way, {@code serverTicks} are done. Client thread: right after {@link #join} it may
     *  still read an older count for one server tick; it then waits that much longer. */
    public void serverDone(long serverTicks) { done = serverTicks; }
    public long done() { return done; }
    /** Client thread: its next tick has to wait for the server's. */
    public boolean clientAhead() { return done - base - ticks <= -1; }
    /** Client thread: at least two ticks behind (after a stall): its frames then offer twice the ticks, or it would stay
     *  that far behind for good, both threads ticking at the same rate. */
    public boolean catchUp() { return done - base - ticks >= 2; }

    // ---- server thread

    /** Before a server tick, {@code serverTicks} done so far: true = skip it (wait for the client). */
    public boolean serverSkip(long serverTicks, long now) {
        StepStats st = stats;
        long t = ticks, ahead = serverTicks - base - t;
        boolean over = step && ahead > lead;
        if (over && now - alive <= waitNanos) { st.serverSkip(); return true; }
        st.serverTick(ahead, t, over);
        return false;
    }
}
