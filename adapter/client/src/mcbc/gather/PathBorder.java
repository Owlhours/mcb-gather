package mcbc.gather;

import baritone.api.BaritoneAPI;
import baritone.api.Settings;
import baritone.api.event.events.PathEvent;
import baritone.api.event.listener.AbstractGameEventListener;

/**
 * How many steps into land that is not loaded one of Baritone's path searches may try before it ends
 * ({@code pathingMaxChunkBorderFetch}, 50). The limit is there for the long walk to a place far outside the loaded land: a path to
 * its edge is all there is to find, so the search may end where it first touches the edge instead of trying the whole edge until
 * its time is up (0.5 s, 4 s when it plans the next piece). It also ends searches that needed more: a way home out of a hill that
 * is longer than the way to the edge. Those find nothing, and nothing again when asked again (seen at view distance 2: a bot stood
 * 37 blocks from home for 114 and 117 such searches).
 *
 * <p>{@code -Dmcbc.pathBorder=N}: N steps for every search of a run. {@code -Dmcbc.pathBorder=stuck:N}: N only from a search that
 * found no path until one finds a path, so walks that go well search no longer than before. Not set: Baritone's own value stays.
 * Baritone's time limits (2 s without a path, 5 s when it plans ahead) hold in any case.
 */
final class PathBorder implements AbstractGameEventListener {
    /** N, 0 = not set; and whether it waits for a search that found nothing. */
    record Opt(int steps, boolean stuck) {
        static Opt of(String v) {
            if (v == null || v.isEmpty()) return new Opt(0, false);
            boolean stuck = v.startsWith("stuck:");
            String n = stuck ? v.substring(6) : v;
            if (!n.matches("[1-9][0-9]{0,8}")) throw new IllegalArgumentException("-Dmcbc.pathBorder=" + v + ": a number of steps, or stuck:<number>");
            return new Opt(Integer.parseInt(n), stuck);
        }
    }

    private static final PathBorder IT = new PathBorder();
    private static boolean heard;

    private Opt opt = new Opt(0, false);
    /** The player's own value while a run is on, else -1. */
    private int own = -1;
    private int failed, freed, found;

    private PathBorder() { }

    /** A run begins or goes on (the player's settings are saved already). */
    static void apply(String property) {
        IT.opt = Opt.of(property);
        if (IT.opt.steps == 0) return;
        Settings.Setting<Integer> s = BaritoneAPI.getSettings().pathingMaxChunkBorderFetch;
        IT.own = s.value;
        IT.failed = IT.freed = IT.found = 0;
        if (IT.opt.stuck) {
            if (!heard) BaritoneAPI.getProvider().getPrimaryBaritone().getGameEventHandler().registerEventListener(IT);
            heard = true;
        }
        else s.value = IT.opt.steps;
        mcbc.McbcMod.LOG.info("[mcbc] path border: {} steps into land that is not loaded{} (Baritone's own: {})", IT.opt.steps, IT.opt.stuck ? " after a search without a path" : "", IT.own);
    }

    /** The run ended or pauses: the player's value is back. */
    static void restore() {
        if (IT.own < 0) return;
        BaritoneAPI.getSettings().pathingMaxChunkBorderFetch.value = IT.own;
        IT.own = -1;
        if (IT.opt.stuck) mcbc.McbcMod.LOG.info("[mcbc] path border: {} searches without a path; let go on {} times, {} of these found one", IT.failed, IT.freed, IT.found);
    }

    @Override
    public void onPathEvent(PathEvent e) {
        if (own < 0 || !opt.stuck) return;
        Settings.Setting<Integer> s = BaritoneAPI.getSettings().pathingMaxChunkBorderFetch;
        if (e == PathEvent.CALC_FAILED) {
            failed++;
            if (s.value != opt.steps) { s.value = opt.steps; freed++; }
        }
        else if (e == PathEvent.CALC_FINISHED_NOW_EXECUTING && s.value != own) { s.value = own; found++; }
    }
}
