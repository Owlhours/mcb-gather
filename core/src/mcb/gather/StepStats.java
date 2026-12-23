package mcb.gather;

import java.util.concurrent.atomic.AtomicIntegerArray;

/**
 * What the step clock ({@link StepClock}) counted, as one line of {@code key=value}. Every field is written by one
 * thread only (client or server, as marked) and is volatile, so no update is lost and any thread may read them.
 */
public final class StepStats {
    /** Counts of small whole numbers, 0..size-1; larger ones count as the last. One writer. */
    static final class Hist {
        final AtomicIntegerArray n;
        Hist(int size) { n = new AtomicIntegerArray(size); }
        void add(long v) { n.incrementAndGet((int) Math.max(0, Math.min(n.length() - 1, v))); }
        /** The smallest value that at least this share of the entries do not exceed; 0 without entries. */
        int pct(double share) {
            long all = 0, seen = 0;
            for (int i = 0; i < n.length(); i++) all += n.get(i);
            if (all == 0) return 0;
            for (int i = 0; i < n.length(); i++) if ((seen += n.get(i)) >= share * all) return i;
            return n.length() - 1;
        }
        int max() { for (int i = n.length() - 1; i > 0; i--) if (n.get(i) > 0) return i; return 0; }
    }

    private final long since;
    StepStats(long now) { since = now; }

    // ---- client thread
    volatile long cTicks, cSkips, rebases, lost, frames, gapMax, gap250, gap1000, cWaits, cWaitNanos, cGiveUps;
    private long lastTick;
    private boolean ticked;
    private int inFrame;
    /** Client ticks in a frame that ticked. */
    final Hist perFrame = new Hist(12);
    /** Server ticks begun beyond the client's, at each client tick. */
    final Hist behind = new Hist(256);

    void frame() {
        if (inFrame > 0) { perFrame.add(inFrame); frames++; }
        inFrame = 0;
    }

    void clientTick(long serverAhead, long now) {
        cTicks++;
        inFrame++;
        behind.add(serverAhead);
        if (ticked) {
            long gap = now - lastTick;
            if (gap > gapMax) gapMax = gap;
            if (gap >= 250_000_000L) gap250++;
            if (gap >= 1_000_000_000L) gap1000++;
        }
        lastTick = now;
        ticked = true;
    }

    /** Lockstep: the client waited this long for a server tick; {@code gaveUp}: in vain. */
    public void clientWaited(long nanos, boolean gaveUp) { cWaits++; cWaitNanos += nanos; if (gaveUp) cGiveUps++; }

    // ---- server thread
    volatile long sTicks, sSkips, sWaits, runOns, runOnTicks;
    private boolean waiting, runningOn;
    private long seen = -1;
    private int old;
    /** At each server tick: how many ticks begun ahead of the client it then is; how far the client is ahead. */
    final Hist sLead = new Hist(256), cLead = new Hist(256);
    /** At each server tick: server ticks since the client's last one (0 = it ticked since the server's last tick):
     *  the age of the position the server acts on. */
    final Hist age = new Hist(256);
    /** Client ticks between two server ticks, when there were any. */
    final Hist burst = new Hist(64);

    void serverSkip() {
        sSkips++;
        if (!waiting) sWaits++;
        waiting = true;
    }

    /** {@code lead}: before this tick; {@code over}: the server should have waited, but had waited too long. */
    void serverTick(long lead, long clientTicks, boolean over) {
        waiting = false;
        sTicks++;
        if (over) { runOnTicks++; if (!runningOn) runOns++; }
        runningOn = over;
        sLead.add(lead + 1);
        cLead.add(-lead);
        if (seen >= 0 && clientTicks > seen) burst.add(clientTicks - seen);
        old = clientTicks == seen ? old + 1 : 0;
        seen = clientTicks;
        age.add(old);
    }

    /** The counters; times in ms. Keys are only ever added, never renamed (the harness reads them). */
    public String line(long now) {
        return "ms=" + (now - since) / 1_000_000
            + " cticks=" + cTicks + " sticks=" + sTicks + " cskip=" + cSkips + " sskip=" + sSkips + " swaits=" + sWaits
            + " rebase=" + rebases + " lost=" + lost + " runon=" + runOns + " runon_ticks=" + runOnTicks
            + " slead_p50=" + sLead.pct(.5) + " slead_p90=" + sLead.pct(.9) + " slead_p99=" + sLead.pct(.99) + " slead_max=" + sLead.max()
            + " clead_p99=" + cLead.pct(.99) + " clead_max=" + cLead.max()
            + " behind_p50=" + behind.pct(.5) + " behind_p99=" + behind.pct(.99) + " behind_max=" + behind.max()
            + " age_p50=" + age.pct(.5) + " age_p90=" + age.pct(.9) + " age_p99=" + age.pct(.99) + " age_max=" + age.max()
            + " burst_p50=" + burst.pct(.5) + " burst_p99=" + burst.pct(.99) + " burst_max=" + burst.max()
            + " frames=" + frames + " tpf_p50=" + perFrame.pct(.5) + " tpf_p99=" + perFrame.pct(.99) + " tpf_max=" + perFrame.max()
            + " gap_max=" + gapMax / 1_000_000 + " gap250=" + gap250 + " gap1000=" + gap1000
            + " cwaits=" + cWaits + " cwait_ms=" + cWaitNanos / 1_000_000 + " cgiveups=" + cGiveUps;
    }
}
