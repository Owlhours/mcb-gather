package mcb.gather;

import mcb.game.GameClock;
import java.util.function.LongUnaryOperator;

/**
 * The client's frame loop and the integrated server's tick loop as vanilla 26.2 runs them (Minecraft.runTick,
 * DeltaTracker.Timer, FramerateLimiter; MinecraftServer.runServer), in virtual time and each on a core of its own, with
 * the {@link StepClock} asked where the mixins ask it. Whichever thread is due first moves on; a client tick's packets
 * reach the server when the tick is over, a server tick's reach the client at its next look.
 */
final class StepSim {
    static final long MS = 1_000_000;

    final StepClock clock;
    final long tick;
    final int fps;
    /** What a tick started at this time takes, and a frame's drawing. */
    LongUnaryOperator serverCost = t -> 3 * MS, clientCost = t -> 2 * MS;
    long drawCost = 2 * MS;
    /** As with -Dmcbc.lockstep (ClientRate.waitForServer, serverTicked, RETRY_NANOS, target). */
    boolean lockstep;
    static final long WAIT = 250 * MS, RETRY = 2 * MS;
    /** Whether a search on another thread is under way at this time (ClientRate.skip and StepHold.skip); null = no StepHold. */
    java.util.function.LongPredicate search;
    final StepPace pace = new StepPace();
    long leftOut;
    /** Advanced where Driver.preTick does it: once for each client tick that runs. */
    final long[] wall = {0};
    long gameFrom;
    final GameClock game = new GameClock(() -> wall[0]);

    long now;
    // server
    long serverAt, nextTick, serverTicks;
    // client
    long clientAt, frameStart, lastMs, clientTicks, maxAhead, maxBehind;
    double residual;
    int left;
    boolean inFrame, drawn;
    /** At each server tick: server ticks since the last one that a client tick had finished before. */
    long delivered, seen, age, maxAge, ageSum, aged;

    StepSim(StepClock clock, int tps, int fps) {
        this.clock = clock; tick = 1000 * MS / tps; this.fps = fps;
        clock.join(0);
    }

    void run(long ms) {
        long end = now + ms * MS;
        while (Math.min(serverAt, clientAt) < end) {
            if (serverAt <= clientAt) { now = Math.max(now, serverAt); server(); }
            else { now = Math.max(now, clientAt); client(); }
        }
        now = end;
    }

    private boolean ticking, waiting, gaveUp;
    private long waitEnd;

    private void server() {
        if (ticking) {   // the tick is over
            ticking = false;
            clock.serverDone(serverTicks);
            if (waiting) clientAt = now;
            if (nextTick > now) { serverAt = nextTick; return; }
        }
        long late = now - nextTick;
        if (late > 1000 * MS + 20 * tick) nextTick += late / tick * tick;
        nextTick += tick;
        if (clock.serverSkip(serverTicks, now)) {
            if (lockstep) nextTick = now + RETRY;
            serverAt = Math.max(now + 1000, nextTick);
            return;
        }
        long d = clientAt > now && inTick ? clientTicks - 1 : clientTicks;
        age = d > seen ? 0 : age + 1;
        seen = d;
        maxAge = Math.max(maxAge, age); ageSum += age; aged++;
        serverTicks++;
        ticking = true;
        serverAt = now + serverCost.applyAsLong(now);
        maxBehind = Math.max(maxBehind, serverTicks - clientTicks);
    }

    private boolean inTick;

    private void client() {
        inTick = false;
        if (!inFrame) {
            clock.frame();
            frameStart = now;
            residual += (now - lastMs) / (double) tick * (lockstep && clock.catchUp() ? 2 : 1);
            lastMs = now;
            int n = (int) residual;
            residual -= n;
            left = Math.min(10, n);
            inFrame = true;
            drawn = false;
            gaveUp = false;
        }
        if (left > 0) {
            if (lockstep && !gaveUp && clock.clientAhead()) {
                if (!waiting) { waiting = true; waitEnd = now + WAIT; }
                if (now < waitEnd) { clientAt = waitEnd; return; }
                gaveUp = true;
            }
            waiting = false;
            left--;
            long st = lockstep ? clock.done() : serverTicks;
            if (search != null && !clock.ahead(st) && !pace.mayTick(search.test(now), now / MS)) { clock.alive(now); leftOut++; return; }
            if (!clock.clientTick(st, now)) return;
            clientTicks++;
            wall[0] = now / MS;
            game.tick(true, false);
            if (clientTicks == 1) gameFrom = game.ms();
            maxAhead = Math.max(maxAhead, clientTicks - serverTicks);
            inTick = true;
            clientAt = now + clientCost.applyAsLong(now);
            return;
        }
        if (!drawn) { drawn = true; clientAt = now + drawCost; return; }
        inFrame = false;
        clientAt = Math.max(now, frameStart + 1000 * MS / fps);
    }

    double tps() { return serverTicks * 1e9 / now; }
    double meanAge() { return ageSum / (double) aged; }
}
