package mcbc;

import java.util.concurrent.CompletableFuture;
import mcb.gather.StepPace;
import mcb.gather.StepWaits;

/**
 * Step mode ({@link ClientRate}) waits for the client thread only. Baritone's path search, the tree scan and the seed map
 * work on other threads and take wall time, so at /tick rate 100 they cost 5 times the game time they cost at 1x (a search
 * that runs into Baritone's 500 ms: 50 ticks standing still, not 10). While one is under way the client ticks at 1x pace
 * ({@link StepPace}); the server follows, as it is never more than a few ticks ahead (ClientRate.LEAD). The game goes on ticking and the
 * server handles its tasks between ticks as before, so nothing such work needs can be held up by this.
 *
 * <p>The same while a chunk near the player is missing: the world is made in wall time, and at /tick rate 100 the bot walks
 * faster than new land comes. Baritone's searches then end at the edge of what is loaded, thousands of times, and the walk
 * is given up on the way.
 *
 * <p>Only with {@code mcbc.clientRate=step}; {@code -Dmcbc.stepHold=off} turns it off, {@code nochunks} only the chunk part.
 */
public final class StepHold {
    private StepHold() { }

    static final boolean ON = ClientRate.STEP && !"off".equals(System.getProperty("mcbc.stepHold"));
    /** Longer than any of them takes: Baritone's searches end after 5 s at most, a tree scan's chunk loading after 60 s. */
    static final long SEARCH_MS = 10_000, SCAN_MS = 95_000;
    private static final boolean CHUNKS = ON && !"nochunks".equals(System.getProperty("mcbc.stepHold"));
    /** A chunk that does not come at all: not at 1x pace for ever. */
    static final long CHUNKS_MS = 300_000;

    private static final StepWaits WAITS = new StepWaits(SEARCH_MS, SCAN_MS, CHUNKS_MS);
    private static boolean look = true;

    /** A search on another thread that the bot stands and waits for. */
    public static <T> CompletableFuture<T> track(CompletableFuture<T> f) {
        if (ON) WAITS.track(f, now());
        return f;
    }

    /** Client thread, right before a tick that is due: true = leave it out (ClientRate.skipTick). */
    static boolean skip() { return ON && WAITS.skip(search(), StepHold::standing, CHUNKS && gap(), now()); }

    /** Client thread: a world was joined or left (ClientRate.skipTick): nothing of the old one is waited for. */
    static void newWorld() {
        if (!ON) return;
        look = true;
        WAITS.newWorld(search());
    }

    /** Client thread: a gathering run starts (ClientRate.runStarts). */
    static void newRun() { WAITS.newRun(); }

    /** Baritone's path search under way, or null. */
    private static Object search() {
        if (!look || !mcbc.Baritones.present()) return null;
        try { return Bari.search(); } catch (RuntimeException | LinkageError e) { return cannot(e); }
    }

    /** (asked only while there is a search) */
    private static boolean standing() {
        try { return Bari.standing(); } catch (RuntimeException | LinkageError e) { cannot(e); return false; }
    }

    private static Object cannot(Throwable e) {
        look = false;
        McbcMod.LOG.warn("[mcbc] step mode: no look at Baritone's path search", e);
        return null;
    }

    private static boolean gap() {
        var mc = net.minecraft.client.Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return false;
        var at = mc.player.chunkPosition();
        return StepPace.gap(mc.level.getChunkSource()::hasChunk, at.x(), at.z(), StepPace.near(mc.options.getEffectiveRenderDistance()));
    }

    private static long now() { return System.nanoTime() / 1_000_000; }

    /** For the run's report, since the world was joined. */
    public static String describe() { return ON ? WAITS.describe() : "off"; }

    /** Only loaded with Baritone present. */
    private static final class Bari {
        private static baritone.api.behavior.IPathingBehavior b() {
            return baritone.api.BaritoneAPI.getProvider().getPrimaryBaritone().getPathingBehavior();
        }

        /** The path search under way, or null (set on this thread, cleared once its path is in place). */
        static Object search() { return b().getInProgress().orElse(null); }

        static boolean standing() { return b().getCurrent() == null; }
    }
}
