package mcbc;

import mcb.gather.StepClock;
import net.minecraft.client.Minecraft;
import net.minecraft.client.server.IntegratedServer;

/**
 * Client tick rate under a raised server tick rate ({@code /tick rate N}), for tests only.
 *
 * <p>Setting {@code mcbc.clientRate} (or env {@code MCBC_CLIENT_RATE}):</p>
 * <ul>
 *   <li>unset: vanilla. The client never ticks faster than 20/s (getTickTargetMillis = max(50 ms, server mspt)).</li>
 *   <li>{@code follow}: the client's tick target is the server's target ms per tick, no 50 ms floor
 *       ({@link mcbc.mixin.ClientRateMixin}). On a busy machine the client then ticks at the target even when the
 *       server falls behind, and its ticks take CPU the server needs.</li>
 *   <li>{@code lock}: follow, and in singleplayer a client tick is skipped while the client is already one tick
 *       ahead of the integrated server's tick count: client and server stay in step, as at 20 TPS on a machine that
 *       keeps up. A client more than 10 ticks behind is re-based to 10 behind (vanilla drops ticks past 10 a frame
 *       too); not in step mode, where the server waits.</li>
 *   <li>{@code step}: lock, and the integrated server also skips a tick while it is more than 2 ticks ahead of the
 *       client's ticks: game time then goes only as fast as the slower of the two (a busy client, a bot that thinks
 *       long, a garbage collection, slows the server too, as it would at 20 TPS on a machine that keeps up). The server
 *       goes on without the client only while the client has no level or another server (a world loading, leaving it),
 *       while the game is paused or sprints ({@code /tick sprint}), and when the client thread has not come by for a
 *       minute (-Dmcbc.stepWaitMs). It skips ticks, it never blocks: its tasks, packets and shutdown go on.</li>
 * </ul>
 */
public final class ClientRate {
    private ClientRate() {}
    public static final String MODE = setting();
    public static final boolean STEP = "step".equals(MODE);
    public static final boolean LOCK = "lock".equals(MODE) || STEP;
    public static final boolean FOLLOW = "follow".equals(MODE) || LOCK;
    /** step: how many ticks the integrated server may run ahead of the client. The client catches up only once per frame,
     *  so game time is capped near (lead + 2) x frames per second (simulated: 40 TPS at 10 frames, 80 at 20): 2 x the tick rate with the frames of {@link #FPS}. */
    public static final int LEAD = opt("lead", 2);
    /** step, off by default (-1): lockstep:N. The client's ticks of one frame no longer run in one burst: before
     *  each one the client waits (at most {@link #WAIT_NANOS}) until the server's tick before it is over, and handles the
     *  packets that have come, as a frame does. The server may run N ticks ahead (then lead is not used). */
    public static final int LOCKSTEP = STEP ? opt("lockstep", -1) : -1;
    /** step, server at 20 TPS or faster: frames a second at least; 0 = half the tick rate ({@link mcb.gather.StepOpts#frames}),
     *  two ticks a frame as at 1x with the test client's 10 frames. Packets are handled once a frame, so this and LEAD decide
     *  how old a position the server acts on (up to 4 ticks with 20 frames and lead 8 at 100 TPS, 1-2 with these). */
    public static final int FPS = opt("fps", 0);
    private static final long WAIT_NANOS = 250_000_000L;
    private static final StepClock CLOCK = new StepClock(STEP, LOCKSTEP >= 0 ? LOCKSTEP : LEAD,
        Long.getLong("mcbc.stepWaitMs", StepClock.STUCK_NANOS / 1_000_000) * 1_000_000, System.nanoTime());
    private static volatile IntegratedServer srv;

    /** -Dmcbc.stepOpts=lead:2,fps:50,lockstep:1: the only way to change these. (The harness's -Dmcbc.stepLead=8 is not read.) */
    private static int opt(String key, int def) { return mcb.gather.StepOpts.get(System.getProperty("mcbc.stepOpts"), key, def); }

    /** The frame rate limit in use, for the game's {@code limit}. */
    public static int frameLimit(int limit) {
        IntegratedServer s = srv;
        return STEP && s != null && s.tickRateManager().tickrate() >= 20 ? Math.max(limit, frames(s)) : limit;
    }

    private static int frames(IntegratedServer s) { return mcb.gather.StepOpts.frames(FPS, s == null ? 20 : s.tickRateManager().tickrate()); }

    private static String setting() {
        String v = System.getProperty("mcbc.clientRate");
        return v == null || v.isEmpty() ? System.getenv("MCBC_CLIENT_RATE") : v;
    }

    /** true = skip this client tick (Minecraft.tick HEAD; called before anything else of ours). */
    public static boolean skipTick(Minecraft mc) {
        if (!LOCK) return false;
        IntegratedServer s = mc.getSingleplayerServer();
        if (s == null || mc.level == null) { left(); return false; }
        if (s != srv) { CLOCK.join(s.getTickCount()); StepHold.newWorld(); srv = s; }   // ticks never go back: gameMs() stays monotonic
        // (paused: the server's ticks stand still, the client's own - screens, keys - go on, uncounted)
        if (mc.isPaused()) { CLOCK.alive(System.nanoTime()); return false; }
        // (the server's ticks stand still once its last player is gone; only a client tick notices the closed connection)
        if (mc.getConnection() == null || !mc.getConnection().getConnection().isConnected()) return false;
        if (LOCKSTEP >= 0) {
            waitForServer(s);
            // (the frame itself handled the packets before its first tick)
            if (handle) {
                mc.packetProcessor().processQueuedPackets();
                ((mcbc.mixin.EventLoopInvoker) mc).mcbc$runAllTasks();
                if (mc.level == null || mc.getSingleplayerServer() != s) { left(); return false; }
            }
            handle = true;
            return skip(CLOCK.done());
        }
        return skip(s.getTickCount());
    }

    /** Client thread: no world of the integrated server's any more. */
    private static void left() {
        if (srv == null) return;
        log("left");
        srv = null;
        StepHold.newWorld();
    }

    private static boolean skip(long serverTicks) {
        long now = System.nanoTime();
        // a search on another thread: 1x pace (asked only for a tick that would run: StepHold counts those)
        if (!CLOCK.ahead(serverTicks) && StepHold.skip()) { CLOCK.alive(now); return true; }
        return !CLOCK.clientTick(serverTicks, now);
    }

    // lockstep, client thread: whether packets may have come since the frame handled them; the wait timed out in this frame
    private static boolean handle, gaveUp;
    private static volatile Thread client;

    /** The server never waits for the client thread, it skips; so this ends with its next tick, or after WAIT_NANOS (once
     *  a frame: a server that hangs costs the client its ticks, not its frames). */
    private static void waitForServer(IntegratedServer s) {
        if (gaveUp || !CLOCK.clientAhead()) return;
        client = Thread.currentThread();
        handle = true;
        long from = System.nanoTime(), until = from + WAIT_NANOS;
        while (CLOCK.clientAhead() && s.isRunning()) {
            long left = until - System.nanoTime();
            if (left <= 0) { gaveUp = true; break; }
            java.util.concurrent.locks.LockSupport.parkNanos(CLOCK, left);
            Thread.interrupted();   // (else park returns at once; FramerateLimiter drops it too)
        }
        CLOCK.stats().clientWaited(System.nanoTime() - from, gaveUp);
    }

    /** IntegratedServer.tickServer RETURN (server thread): the tick is over. */
    public static void serverTicked(IntegratedServer s) {
        if (LOCKSTEP < 0 || s != srv) return;
        CLOCK.serverDone(s.getTickCount());
        java.util.concurrent.locks.LockSupport.unpark(client);
    }

    /** Lockstep: after a skipped server tick the server looks again this soon, not a whole tick later. 0 = off. */
    public static final long RETRY_NANOS = LOCKSTEP >= 0 ? 2_000_000L : 0;

    /** The client's ms per tick, for a server's of {@code ms}. */
    public static float target(float ms) { return LOCKSTEP >= 0 && srv != null && CLOCK.catchUp() ? ms / 2 : ms; }

    /** Minecraft.runTick HEAD: a new frame. */
    public static void frame() {
        if (!LOCK) return;
        CLOCK.frame();
        handle = gaveUp = false;
    }

    /** Game-time ms of the client: its ticks (counted in lock/step mode) x 50. */
    public static long gameMs() { return CLOCK.ticks() * 50; }

    /** IntegratedServer.tickServer HEAD (server thread): true = skip this server tick (step mode). */
    public static boolean serverSkip(IntegratedServer s) {
        if (!LOCK || s != srv) return false;
        long now = System.nanoTime();
        if (now - logged >= LOG_NANOS) { logged = now; log("running"); }
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.getSingleplayerServer() != s || mc.isPaused() || s.tickRateManager().isSprinting()) return false;
        if (LOCKSTEP >= 0) CLOCK.serverDone(s.getTickCount());
        return CLOCK.serverSkip(s.getTickCount(), now);
    }

    // ---- the counters, one line in the client log: every 15 s (from the server thread, so also while the client hangs),
    // at the end of a gathering run, and when the world is left. What counts for a run is its "end" line, else the last "running".
    private static final long LOG_NANOS = 15_000_000_000L;
    private static volatile long logged = System.nanoTime();

    /** Any thread: logs the counters ({@link mcb.gather.StepStats#line}). */
    public static void log(String at) {
        if (LOCK) McbcMod.LOG.info("[mcbc] stepclock at={} mode={} lead={} lockstep={} fps={} {} {}", at, MODE, LOCKSTEP >= 0 ? LOCKSTEP : LEAD, LOCKSTEP >= 0 ? 1 : 0, frames(srv), mcbc.gather.OwnModes.line(), CLOCK.stats().line(System.nanoTime()));
        // without the step clock only which walker and miner it was (a test harness reads this line's words)
        else if (at.equals("end")) McbcMod.LOG.info("[mcbc] stepclock at=end mode=off {}", mcbc.gather.OwnModes.line());
    }

    /** A gathering run starts: its counters start at 0. */
    public static void runStarts() {
        if (!LOCK) return;
        String bad = mcb.gather.StepOpts.unknown(System.getProperty("mcbc.stepOpts"));
        if (!bad.isEmpty()) McbcMod.LOG.warn("[mcbc] stepOpts: not understood, ignored: {}", bad);
        for (String old : new String[] {"mcbc.stepFps", "mcbc.lockstep"})
            if (System.getProperty(old) != null) McbcMod.LOG.warn("[mcbc] -D{} is not read any more, use -Dmcbc.stepOpts=lead:2,fps:50,lockstep:1", old);
        log("before");
        StepHold.newRun();
        CLOCK.resetStats(System.nanoTime());
    }
}
