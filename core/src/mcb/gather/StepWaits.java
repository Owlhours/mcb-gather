package mcb.gather;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;

/**
 * Which work off the client thread the sped-up test client waits for (step mode, mcbc.StepHold), and the counts for the run's
 * report. Whether a tick may come is up to {@link StepPace}.
 *
 * <p>Nothing here outlives its world. A scan that is cut off when the world is left never ends (its server is gone), and one
 * kept for the next world held that world at 1x pace, 20 ticks a second for up to 95 s (seen with three worlds in one client).
 * A scan does not outlive its run either: the next run in the same world does not wait for it.</p>
 *
 * <p>{@link #track} from any thread, the rest from the client thread.</p>
 */
public final class StepWaits {
    private record Scan(CompletableFuture<?> f, long since) { }

    private final long searchMs, scanMs, chunksMs;
    private final CopyOnWriteArrayList<Scan> scans = new CopyOnWriteArrayList<>();
    private StepPace pace = new StepPace(), area = new StepPace();
    /** The search that was under way when the world changed: the old world's, not waited for. */
    private Object old;
    // waits, their wall ms (standing: no path to walk on; ahead: planned while walking; scans; chunks), ticks left out
    private int waits;
    private long standMs, aheadMs, scansMs, chunkMs, left, lastMs;
    private int kind;   // of the wait under way: 0 none, 1 standing, 2 ahead, 3 scan, 4 chunks

    /** The longest each may count: a path search, a scan, a chunk that does not come. */
    public StepWaits(long searchMs, long scanMs, long chunksMs) { this.searchMs = searchMs; this.scanMs = scanMs; this.chunksMs = chunksMs; }

    /** A search on another thread that the bot stands and waits for. */
    public void track(CompletableFuture<?> f, long now) { if (!f.isDone()) scans.add(new Scan(f, now)); }

    /**
     * Right before a tick that is due: true = leave it out. {@code search}: the path search under way (told apart by identity)
     * or null; {@code standing}: whether there is no path to walk on meanwhile; {@code gap}: a chunk near the player is missing.
     */
    public boolean skip(Object search, BooleanSupplier standing, boolean gap, long now) {
        if (!scans.isEmpty()) scans.removeIf(s -> s.f.isDone() || now - s.since > scanMs);
        if (search != old) old = null;
        int b = pace.counts(old == null ? search : null, now, searchMs) ? standing.getAsBoolean() ? 1 : 2 : 0;
        boolean g = area.counts(gap ? area : null, now, chunksMs);
        int k = !scans.isEmpty() ? 3 : b != 0 ? b : g ? 4 : 0;
        if (kind == 1) standMs += now - lastMs; else if (kind == 2) aheadMs += now - lastMs; else if (kind == 3) scansMs += now - lastMs; else if (kind == 4) chunkMs += now - lastMs;
        if (k != 0 && kind == 0) waits++;
        kind = k;
        lastMs = now;
        if (pace.mayTick(k != 0, now)) return false;
        left++;
        return true;
    }

    /** A world was joined or left: nothing of the old one is waited for or counted. {@code search}: the path search still under way, or null. */
    public void newWorld(Object search) {
        scans.clear();
        pace = new StepPace();
        area = new StepPace();   // (a gap counts for its limit from when it was first seen: the old world's would be over at once)
        old = search;
        waits = kind = 0;
        standMs = aheadMs = scansMs = chunkMs = left = 0;
    }

    /** A gathering run starts: what an earlier one was looking for is nobody's wait any more. */
    public void newRun() { scans.clear(); }

    /** For the run's report, since the world was joined. */
    public String describe() {
        return "waits " + waits + ", standing " + standMs + " ms, ahead " + aheadMs + " ms, scans " + scansMs + " ms, ticks left out " + left + ", chunks " + chunkMs + " ms";
    }
}
