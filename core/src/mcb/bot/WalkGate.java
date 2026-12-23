package mcb.bot;

import mcb.build.StateInfo;

/**
 * (own walker) Doors, fence gates and trapdoors on the way, free of Minecraft so that it can be tested: what to do this tick on a step that
 * leads through a closed one ({@link #step}), and closing it again behind ({@link #close}). The order is the builder's ({@link Moves#passGate},
 * {@link Moves#ladder}): stand in the middle of the cell before it, click what is in the way, step through, close it. The world is read again
 * every tick, so a click the server takes back, or a door somebody else moves, is simply seen.
 */
public final class WalkGate {
    /**
     * STAND: to the middle of the cell before it, slowly; CLICK: use the block at (cx,cy,cz), nothing else; WAIT: stand still;
     * GO: the way is open, make the step; SHUT: it does not open, plan another way.
     */
    public enum Do { STAND, CLICK, WAIT, GO, SHUT }

    /** Clicks on one cell before it is given up, and ticks to wait for a click to show. */
    public static final int TRIES = 3, WAIT_TICKS = 10;
    /** Ticks for the whole step (a ladder step, once open, has the follower's own stall clock). */
    static final int LIMIT = 160;
    /** The thickness of a door leaf, and half a player's width. */
    private static final double LEAF = 0.1875, HALF = 0.3;

    /** The block to click after {@link Do#CLICK}. */
    public int cx, cy, cz;
    public long passed, shut, leftOpen;

    /** What the walker has clicked away and must put back: the cell, the state it had, and the clicks spent on closing it. */
    private static final class Opened { int x, y, z, was, tries; }
    private final java.util.List<Opened> opened = new java.util.ArrayList<>();
    private WalkPlan.Leg leg;
    private int k, before, wait, ticks;
    private boolean running;
    /** Clicks per cell of the step: own feet, own head, next feet, next head; a trapdoor counts as the third. */
    private final int[] tries = new int[4];

    /** Whether something is still to be passed or closed: the walk is not over yet, even within range of its goal. */
    public boolean busy() { return running || !opened.isEmpty(); }

    /** Whether something stands open behind that the body is not clear of yet: the leg's last step is not done before it is closed. */
    public boolean behind() { return !running && !opened.isEmpty(); }

    /** Told every tick where the follower is: a step that is done or dropped is left, and what it opened may be closed. */
    public void at(WalkPlan.Leg l, int idx) {
        if (!running || l == leg && idx == k) return;
        running = false; wait = 0;
        if (l == leg && idx > k) passed++;
        leg = null;
    }

    /** Somebody else steers from here on: what still stands open is left. */
    public void forget() { running = false; leg = null; wait = 0; leftOpen += opened.size(); opened.clear(); }

    /** Whether step k of the leg goes through something to be opened first (a trapdoor on a ladder only while it is shut). */
    public static boolean needed(WalkPlan.World w, WalkPlan.Leg l, int k) {
        return l.move[k] == Nav.GATE || l.move[k] == Nav.LADDER && StateInfo.rung[w.get(l.xyz[3 * k], l.xyz[3 * k + 1], l.xyz[3 * k + 2])] == 3;
    }

    /** Which cell shuts the way of step k (0, 1: the bot's own feet and head cell, 2, 3: the next ones), -1 none: as Nav.doorway. */
    private static int blocker(WalkPlan.World w, WalkPlan.Leg l, int k) {
        if (l.move[k] == Nav.LADDER) return needed(w, l, k) ? 2 : -1;
        int d = dir(l, k);
        for (int c = 0; c < 4; c++) {
            int s = w.get(l.xyz[3 * (k - (c < 2 ? 1 : 0))], l.xyz[3 * (k - (c < 2 ? 1 : 0)) + 1] + (c & 1), l.xyz[3 * (k - (c < 2 ? 1 : 0)) + 2]);
            if ((StateInfo.doorEdges[s] >> (c < 2 ? d : d ^ 1) & 1) != 0 || c == 2 && StateInfo.closedGate[s]) return c;
        }
        return -1;
    }

    private static int dir(WalkPlan.Leg l, int k) {
        int dx = l.xyz[3 * k] - l.xyz[3 * k - 3], dz = l.xyz[3 * k + 2] - l.xyz[3 * k - 1];
        return dx > 0 ? 0 : dx < 0 ? 1 : dz > 0 ? 2 : 3;
    }

    /** What to do on step k, with the feet at (x,y,z); {@code climbing}: in a ladder's cell (it cannot stand still there, and need not);
     *  {@code sneaking}: a click would go to the item in the hand, so not yet. */
    public Do step(WalkPlan.World w, WalkPlan.Leg l, int idx, double x, double y, double z, boolean onGround, boolean climbing, boolean sneaking, double speed) {
        if (!running || leg != l || k != idx) { running = true; leg = l; k = idx; wait = 0; ticks = 0; java.util.Arrays.fill(tries, 0); }
        int c = blocker(w, l, k);
        if (c < 0 && l.move[k] == Nav.LADDER) return Do.GO;
        if (++ticks > LIMIT) { shut++; return Do.SHUT; }
        if (wait > 0) {
            if (w.get(cx, cy, cz) != before) wait = 0;
            else if (--wait > 0) return Do.WAIT;
        }
        if (c < 0) return Do.GO;
        int f = 3 * (k - (c < 2 ? 1 : 0)), qx = l.xyz[f], qy = l.xyz[f + 1] + (c & 1), qz = l.xyz[f + 2], s = w.get(qx, qy, qz);
        if (!StateInfo.handDoor[s] && !StateInfo.handTrapdoor[s] || tries[c] >= TRIES) { shut++; return Do.SHUT; }
        if (!climbing || l.move[k] != Nav.LADDER) {
            if (!onGround) return Do.WAIT;
            if (Math.hypot(l.xyz[3 * k - 3] + 0.5 - x, l.xyz[3 * k - 1] + 0.5 - z) > 0.2) return Do.STAND;
            if (speed > 0.03) return Do.WAIT;
        }
        if (sneaking) return Do.WAIT;
        tries[c]++;
        boolean known = false;
        for (Opened o : opened) known |= o.x == qx && o.y == qy && o.z == qz;
        if (!known) { Opened o = new Opened(); o.x = qx; o.y = qy; o.z = qz; o.was = s; opened.add(o); }
        return click(qx, qy, qz, s);
    }

    private Do click(int x, int y, int z, int state) { cx = x; cy = y; cz = z; before = state; wait = WAIT_TICKS; return Do.CLICK; }

    /** Whether a GATE step is made: past the middle of the next cell, so that a leaf on its near side can close behind the bot. */
    public static boolean through(WalkPlan.Leg l, int k, double x, double y, double z) {
        double dx = x - l.xyz[3 * k] - 0.5, dz = z - l.xyz[3 * k + 2] - 0.5;
        double along = dx * (l.xyz[3 * k] - l.xyz[3 * k - 3]) + dz * (l.xyz[3 * k + 2] - l.xyz[3 * k - 1]);
        return along >= 0 && Math.abs(dx) < 0.45 && Math.abs(dz) < 0.45 && Math.abs(y - l.xyz[3 * k + 1]) < 0.6;
    }

    /**
     * Closes what was opened, as soon as the body is out of its way and before anything else is done (it is in reach then): CLICK, WAIT, or null
     * when there is nothing to do now. Whatever stands as it was found, is gone, or is out of reach is forgotten.
     */
    public Do close(WalkPlan.World w, double x, double y, double z, boolean onGround, boolean sneaking) {
        if (running) return null;
        for (int i = opened.size() - 1; i >= 0; i--) {
            Opened o = opened.get(i);
            int s = w.get(o.x, o.y, o.z);
            if (StateInfo.doorEdges[s] == StateInfo.doorEdges[o.was] && StateInfo.closedGate[s] == StateInfo.closedGate[o.was] && StateInfo.rung[s] == StateInfo.rung[o.was]
                || !StateInfo.handDoor[s] && !StateInfo.handTrapdoor[s]) { opened.remove(i); wait = 0; continue; }
            if (Math.abs(o.x + 0.5 - x) > 5 || Math.abs(o.z + 0.5 - z) > 5 || Math.abs(o.y - y) > 6) { opened.remove(i); leftOpen++; wait = 0; continue; }
            if (!clear(o, x, y, z, onGround)) continue;
            if (wait > 0 && cx == o.x && cy == o.y && cz == o.z && --wait > 0) return Do.WAIT;
            if (sneaking) return Do.WAIT;
            if (o.tries++ >= TRIES) { opened.remove(i); leftOpen++; continue; }
            return click(o.x, o.y, o.z, s);
        }
        return null;
    }

    /** Whether the body is out of the place the block takes once it stands as it was found. */
    private static boolean clear(Opened o, double x, double y, double z, boolean onGround) {
        double x0 = o.x, x1 = o.x + 1, z0 = o.z, z1 = o.z + 1;
        if (StateInfo.handTrapdoor[o.was]) {
            // (from above only when standing on something; from below the head must be under it)
            if (y >= o.y + 0.99 && onGround || y <= o.y - 0.99) return true;
        } else {
            if (y >= o.y + 2 || y <= o.y - 2) return true;
            int e = StateInfo.doorEdges[o.was];
            if (e == 1) x0 = x1 - LEAF; else if (e == 2) x1 = x0 + LEAF; else if (e == 4) z0 = z1 - LEAF; else if (e == 8) z1 = z0 + LEAF;
        }
        return x + HALF <= x0 + 0.02 || x - HALF >= x1 - 0.02 || z + HALF <= z0 + 0.02 || z - HALF >= z1 - 0.02;
    }
}
