package mcb.bot;

/**
 * (own walker) The follower's choices on a level run of walk steps, free of Minecraft so that they can be tested: which cell of the leg
 * to steer at, and which cells count as passed.
 */
public final class WalkFollow {
    private WalkFollow() { }

    /** How far ahead of the next cell it steers on a level run. */
    public static final int AHEAD = 3;
    /** A cell of a level run counts as passed this near to its middle (the corners of the 4-way staircase are cut). */
    public static final double PASS = 0.75;

    private static boolean level(WalkPlan.Leg l, int k, int m) { return l.move[m] == Nav.WALK && l.xyz[3 * m + 1] == l.xyz[3 * k + 1]; }

    /**
     * The cell to steer at when k is next: up to {@link #AHEAD} further along the level run, but only as far as every cell of the rectangle
     * between the one before k and it can be stood in (else the straight line leaves the way: a hole, an edge, a trunk in the corner).
     */
    public static int aim(WalkPlan.Leg l, int k, Nav.CellRule standable) { return aim(l, k, standable, (x, y, z) -> false); }

    /** The same with {@code leaf}: the cells with a door leaf at feet or head height. One can stand in them, but not cut across the leaf: no corner is cut there. */
    public static int aim(WalkPlan.Leg l, int k, Nav.CellRule standable, Nav.CellRule leaf) {
        int j = k;
        if (l.move[k] != Nav.WALK) return k;
        int y = l.xyz[3 * k + 1], ax = l.xyz[3 * (k - 1)], az = l.xyz[3 * (k - 1) + 2];
        while (j + 1 < l.length && j < k + AHEAD && level(l, k, j + 1)) {
            int bx = l.xyz[3 * (j + 1)], bz = l.xyz[3 * (j + 1) + 2];
            for (int x = Math.min(ax, bx); x <= Math.max(ax, bx); x++) for (int z = Math.min(az, bz); z <= Math.max(az, bz); z++) {
                if (ax != bx && az != bz && leaf.ok(x, y, z)) return j;
                boolean own = false;
                for (int m = k - 1; m <= j + 1 && !own; m++) own = l.xyz[3 * m] == x && l.xyz[3 * m + 2] == z;
                if (!own && !standable.ok(x, y, z)) return j;
            }
            j++;
        }
        return j;
    }

    /**
     * The furthest cell from k to {@code aim} of the level run that the bot is at (feet at x, z on the ground, on that level), or k - 1 if none.
     * Not only k: steering at a cell further on, it goes by k at more than {@link #PASS} and never comes back to it.
     */
    public static int passed(WalkPlan.Leg l, int k, int aim, double x, double z) {
        // at the end of the run (the leg's last cell, or the one before a jump, a drop ...) all before it is passed; itself it must be reached properly
        boolean runEnd = aim > k && (aim == l.length - 1 || !level(l, k, aim + 1));
        if (runEnd && Math.hypot(l.xyz[3 * aim] + 0.5 - x, l.xyz[3 * aim + 2] + 0.5 - z) < PASS) return aim - 1;
        for (int m = aim; m >= k; m--) {
            if (m == l.length - 1) continue;   // (the leg's last cell is reached, not passed)
            if (level(l, k, m) && level(l, k, m + 1) && Math.hypot(l.xyz[3 * m] + 0.5 - x, l.xyz[3 * m + 2] + 0.5 - z) < PASS) return m;
        }
        return k - 1;
    }
}
