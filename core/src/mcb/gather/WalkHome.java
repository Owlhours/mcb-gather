package mcb.gather;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * When the walk back to the start point may climb with blocks the run otherwise keeps: the decisions of GoHome in the
 * client's GatherRun, without the game. Two rules, each firing once per walk; heights are block y of the bot's feet
 * and of home, times are ticks.
 */
public final class WalkHome {
    private WalkHome() {}

    /** The walk back counts as stuck after more than this many ticks without getting closer. */
    public static final int STUCK_TICKS = 20 * 20;

    /**
     * Stuck right below the start point (a tree top that still stands): 2 to 12 below it, within 6 sideways.
     * {@code dx}, {@code dz}: bot minus home.
     */
    public static boolean climbBelowStart(boolean atHome, boolean climbed, int botY, int homeY, int dx, int dz, int sinceGain) {
        return !atHome && !climbed && botY < homeY - 1 && homeY - botY <= 12
                && Math.hypot(dx, dz) <= 6 && sinceGain > STUCK_TICKS;
    }

    /**
     * The blocks to gather before going up to a raised home: the pillar's height under the home cell, or the climb from
     * where the bot stands now if that is more (at most 40), and 3 to spare. (Seen: a box 17 over
     * the gathering ground took 13 dirt more than the 4-9 measured under the home.)
     */
    public static int pillarSlack(int pillarHeight, int botY, int homeY) {
        return Math.max(pillarHeight, Math.max(0, Math.min(40, homeY - botY))) + 3;
    }

    /** A walk that got no closer is dropped and asked for again, at most once per {@link #STUCK_TICKS}. */
    public static boolean repathDue(boolean atHome, int sinceGain, int sinceRepath) {
        return !atHome && sinceGain > STUCK_TICKS && sinceRepath > STUCK_TICKS;
    }

    /**
     * Asked when {@link #repathDue}: 3 or more below a home that is not a raised one, at any distance. (A raised home
     * has its own pillar.)
     */
    public static boolean climbBelowHome(boolean climbed, boolean raised, int botY, int homeY) {
        return !raised && !climbed && botY <= homeY - 3;
    }

    /** {@link #climbBelowHome(boolean, boolean, int, int)}, but more than 32 blocks from home only after 35 s without gain. */
    public static boolean climbBelowHome(boolean climbed, boolean raised, int botY, int homeY, double dist, int sinceGain) {
        return climbBelowHome(climbed, raised, botY, homeY) && (dist <= 32 || sinceGain > 20 * 35);
    }

    /** The kinds {@link #climbBelowHome} may use: the build's temporary kinds, then the other scaffolding kinds. */
    public static Set<String> climbKinds(List<String> tempKinds, String[] scaffoldKinds) {
        Set<String> kinds = new LinkedHashSet<>(tempKinds);
        for (String k : scaffoldKinds) kinds.add(k);
        return kinds;
    }
}
