package mcb.bot;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import mcb.build.StateInfo;

/**
 * (own pathfinder for gathering) Walks over the real world, not over a build site: the builder's route
 * search ({@link Nav}) on a window of the world around the start, in legs. Nothing here knows Minecraft: the world is a state lookup
 * ({@link World}), unknown cells read as solid (the window must not be planned through places the client has not loaded).
 *
 * <p>A leg is a route inside one window (96 x 64 x 96 cells around the start, shifted towards the goal). A goal further away than
 * the window gets an intermediate goal: the standable cell nearest to the point on the line to the goal, at about 40 blocks, and if
 * no route reaches it the same at other angles. The caller walks the leg, then plans again from where the bot stands.
 *
 * <p>Moves used: walk, jump up one block, drop up to 3 blocks (no fall damage), swim only where {@link Grid} allows it (survival
 * env switch). No pillaring, bridging, digging or gaps; the bot never breaks or places anything here.
 */
public final class WalkPlan {
    /** The world as the client knows it: a block state id (StateInfo numbering); unloaded cells must read as solid. */
    public interface World { int get(int x, int y, int z); }

    /** One leg: cells (x,y,z triples, first = start) and the move kind arriving at each (Nav.WALK ...). */
    public static final class Leg {
        public int[] xyz;
        public byte[] move;
        public int length;
        /** The last cell is within range of the real goal (not just of an intermediate one). */
        public boolean arrives;
        public int endX() { return xyz[3 * (length - 1)]; }
        public int endY() { return xyz[3 * (length - 1) + 1]; }
        public int endZ() { return xyz[3 * (length - 1) + 2]; }
    }

    public static final int HALF = 48, DOWN = 24, UP = 40;
    /** The window moved down by this much (on a tree top the ground is under it): see {@link #plan}. */
    private static final int LOWER = 20;
    private boolean low;
    private int down() { return low ? DOWN + LOWER : DOWN; }
    private int up() { return low ? UP - LOWER : UP; }
    /** Legs found only with the window moved down. */
    public long lowLegs;
    /** Blocks a drop may be (3 = no fall damage). */
    public int maxDrop = 3;
    /** Swim along the surface of water (and leave it onto a bank one block up); off: water is walked round or waded (the builder's old picture). */
    public boolean swim = true;
    /** Loose blocks the bot can spend on pillaring up (set by the caller before plan): under 4 no pillar is planned; a leg never uses more than this minus 2. */
    public int blocks;
    /** Digging: the rule for which cell may be broken and how many ticks it takes (-1 = no); null = no digging. Tried after walking and pillaring. */
    public Nav.MineRule mineRule;
    /** Route cost of a broken cell, on top of its ticks, where the way is known to lead through rock (a step walked costs 5, about its ticks):
     *  {@link #heightLeg}, and the second try at the goal itself. With the builder's 400 a stair up through 30 of rock is out of any budget. Not
     *  used for the legs to intermediate goals: cheap digging there led far walks into hills they had walked round. */
    private static final int CHEAP_MINE = 40;
    /** Where a loose block may be put down for a pillar (the base refuses placements: BaseGuard); default: anywhere. */
    public Nav.CellRule pillarRule = (x, y, z) -> true;
    /** Search budget per route question (cells expanded). */
    public int budget = 60000;
    /** Counters: legs asked, routes that failed. */
    public long asked, failed;
    private final World w;
    private boolean lastExhausted;
    /** The last route question ended in a dig search stopped by its budget. */
    private boolean lastMineCut;

    public WalkPlan(World w) { this.w = w; }

    /** What lava, powder snow and vines are to the walker (in the shared tables only while one of the questions here runs). */
    private final WalkMarks marks = new WalkMarks();
    /** State s is climbed like a ladder (vines: which blocks these are is the game's to say). */
    public void rung(int s) { marks.rung(s); }
    /** State s is no way through, like lava (a portal). */
    public void shut(int s) { marks.shut(s); }

    /** Route cost of a cell the gather's lava alarm goes off at (lava or fire within 1 sideways, 1 below to 3 above: GatherRun.hazardNear, which
     *  stops the step, flees, and after 7 alarms ends the run) and of a cell with the body in a berry bush: about 8 steps of a way round. A cost and
     *  no ban: a start beside lava or in a bush must still get out. */
    private static final byte HARM = 40;

    /** Whether the cell is one to swim in at the surface (water at the feet, air above, nowhere to wade). */
    public boolean swimCell(int x, int y, int z) {
        marks.on();
        try { return smallWindow(x, y, z).swimCell(x, y, z); } finally { marks.off(); }
    }

    /**
     * Whether the walker holds jump on a move one up ({@code dist} = sideways to the cell). On land a jump is one press from the ground. In water it has to stay
     * held: a press adds only 0.04 upwards, and let go off the ground the player sinks back (seen: 80 ticks at y 62.00-62.08 against a bank of 63).
     */
    public static boolean jumpNow(boolean up, boolean onGround, boolean inWater, double dist) { return up && (onGround || inWater) && dist < 1.3; }

    /** Whether a player can stand with the feet in cell (x,y,z) (stand16 of a window is the rule the route search uses). */
    public boolean standable(int x, int y, int z) {
        marks.on();
        try { return smallWindow(x, y, z).stand16(x, y, z) >= 0; } finally { marks.off(); }
    }

    /** Whether the follower may cut across the cell on its way to a later one: standable, and none the route search would have paid {@link #HARM} for. */
    public boolean cuttable(int x, int y, int z) {
        for (int yy = y - 1; yy <= y + 3; yy++) for (int zz = z - 1; zz <= z + 1; zz++) for (int xx = x - 1; xx <= x + 1; xx++) if (marks.alarm[w.get(xx, yy, zz)]) return false;
        return !marks.thorns[w.get(x, y, z)] && !marks.thorns[w.get(x, y + 1, z)] && standable(x, y, z);
    }

    /**
     * The next powder snow cell to break when the body (feet at height y) is in some, head first, or null. The bot sinks in and cannot jump out,
     * and a hazard cell is no stand to plan from: it is broken before a leg is asked for (the builder's Moves.snowEscape).
     */
    public int[] snowAt(int x, double y, int z) {
        for (int yy = (int) Math.floor(y + 1.79); yy >= (int) Math.floor(y + 0.01); yy--) if (StateInfo.powder[w.get(x, yy, z)]) return new int[] {x, yy, z};
        return null;
    }

    /** The digging rule on a walk too long for digging, just after {@link #snowAt} left a hole at (hx,hy,hz): powder snow, and what is within 4 of the hole. */
    public Nav.MineRule outOfSnow(Nav.MineRule rule, int hx, int hy, int hz) {
        return (x, y, z) -> StateInfo.powder[w.get(x, y, z)] || Math.abs(x - hx) <= 4 && Math.abs(y - hy) <= 4 && Math.abs(z - hz) <= 4 ? rule.ticks(x, y, z) : -1;
    }

    /** Whether a door leaf stands in the cell (x,y,z) or the one above, on whichever side. */
    public boolean leaf(int x, int y, int z) { return StateInfo.doorEdges[w.get(x, y, z)] != 0 || StateInfo.doorEdges[w.get(x, y + 1, z)] != 0; }

    private Grid smallWindow(int x, int y, int z) {
        int n = 8;
        Grid g = new Grid(x, y, z, 1, 1, 1, new char[1], x - 4, y - 4, z - 4, n, n, 9, 1, false);
        g.swimOn = swim;
        for (int yy = 0; yy < 9; yy++) for (int zz = 0; zz < n; zz++) for (int xx = 0; xx < n; xx++) g.cur[(yy * n + zz) * n + xx] = (char) w.get(x - 4 + xx, y - 4 + yy, z - 4 + zz);
        return g;
    }

    /** The next leg from (sx,sy,sz) towards a cell within {@code range} blocks (horizontally; vertically range + 1) of (gx,gy,gz); null if none. */
    /** A drop that hurts but does not kill (6 = 3 damage), allowed only when no leg is found without it (0 = never): off a tree's crown, a ledge with no way down. Set by the caller from the bot's health. */
    public int hurtDrop;
    /** Steps the follower could not make (a jump into a ceiling the picture does not show, ...): never planned again until cleared. World cells (from, to). */
    private final java.util.List<int[]> blocked = new java.util.ArrayList<>();
    public void blockEdge(int ax, int ay, int az, int bx, int by, int bz) { blocked.add(new int[] {ax, ay, az, bx, by, bz}); }
    public void clearBlocked() { blocked.clear(); }
    public int blockedCount() { return blocked.size(); }
    public long hurtDrops;
    private boolean oneWayOk;

    public Leg plan(int sx, int sy, int sz, int gx, int gy, int gz, int range) {
        marks.on();
        long[] asks = {sx, sy, sz, gx, gy, gz, range, blocks, hurtDrop, mineRule == null ? 0 : 1, round ? 1 : 0, blocked.size()};
        thorough = !(java.util.Arrays.equals(asks, fruitless) && now - fruitlessAt >= 0 && now - fruitlessAt < 600);
        try {
            Leg l = planMarked(sx, sy, sz, gx, gy, gz, range);
            if (l != null) fruitless = null; else if (thorough) { fruitless = asks; fruitlessAt = now; }
            return l;
        } finally { marks.off(); thorough = true; }
    }

    /** The last question that got no leg from the long searches either, and when. The walker asks it again every 2 s, 20 times over, and a no from the
     *  long ones takes seconds of the game's thread (seen: a chest not to be reached without digging, 3 s each, a survey of 168 s): not again for 30 s. */
    private long[] fruitless;
    private long fruitlessAt;
    private boolean thorough = true;
    /** Long searches made after the usual ones found nothing (the lowered window, a search without the effort limit). */
    public long longSearches;

    private Leg planMarked(int sx, int sy, int sz, int gx, int gy, int gz, int range) {
        Leg l = plan0(sx, sy, sz, gx, gy, gz, range);
        if (l == null && hurtDrop > maxDrop) {
            int was = maxDrop;
            maxDrop = hurtDrop; oneWayOk = true;   // (a drop that hurts is a one-way step by nature: the leg needs no way back)
            try { l = plan0(sx, sy, sz, gx, gy, gz, range); } finally { maxDrop = was; oneWayOk = false; }
            if (l != null) hurtDrops++;
        }
        if (l == null && thorough && !low && cGrid != null && openBelow(cGrid)) {
            // on a jungle's canopy, 30 over the ground: the way down the vines leaves the window at its lower edge, so there was no way for 3 minutes
            low = true; longSearches++;
            try { l = planMarked(sx, sy, sz, gx, gy, gz, range); } finally { low = false; }
            if (l != null) lowLegs++;
        }
        return l;
    }

    /** Whether the lowest layer of the window is mostly open: the ground lies deeper. */
    private static boolean openBelow(Grid g) {
        int n = 0, open = 0;
        for (int z = 0; z < 2 * HALF; z += 6) for (int x = 0; x < 2 * HALF; x += 6) { n++; if (g.passable(g.x0 + x, g.y0 + 1, g.z0 + z)) open++; }
        return open * 2 > n;
    }

    private Leg plan0(int sx, int sy, int sz, int gx, int gy, int gz, int range) {
        asked++;
        long dx = gx - sx, dz = gz - sz;
        double dist = Math.sqrt((double) dx * dx + (double) dz * dz);
        Grid g = window(sx, sy, sz, gx, gy, gz);
        Nav nav = navFor(g);
        nav.towersOn = false; nav.gapOn = false; nav.snowOn = false; nav.mine = null;
        nav.maxFall16 = maxDrop * 16;
        for (int[] e : blocked) if (g.in(e[0], e[1], e[2]) && g.in(e[3], e[4], e[5])) nav.blockedEdges.add(Nav.edge(g.idx(e[0], e[1], e[2]), g.idx(e[3], e[4], e[5])));
        nav.swimUp = swim;
        nav.climbFromGround = true;
        nav.throughGates = true;
        // in powder snow that may not be broken (the base's): on its floor the bot does stand, and can wade out on the level
        if (g.in(sx, sy, sz) && StateInfo.powder[g.get(sx, sy, sz)] && StateInfo.colTop[g.get(sx, sy - 1, sz)] == 16) nav.startH = 0;
        // a goal above or below the window (home 90 over the bottom of a shaft): no cell of it is in the picture, whatever the distance sideways
        boolean tall = gy - range - 1 > sy + up() - 3 || gy + range + 1 < sy - down() + 1;
        if (tall && dist <= HALF - 8) { Leg l = heightLeg(g, nav, sx, sy, sz, gx, gy, gz); if (l != null) return l; }
        if (dist <= HALF - 8) {
            Leg l;
            direct = true; pillarsCut = false;
            try {
                l = route(g, nav, sx, sy, sz, gx, gy, gz, range);
                // (the dig search ran out of budget, not out of cells: once more with digging cheap)
                if (l == null && mineRule != null && lastMineCut) {
                    nav.mineCost = CHEAP_MINE;
                    try { l = route(g, nav, sx, sy, sz, gx, gy, gz, range); } finally { nav.mineCost = Nav.C_MINE; }
                }
                if (l == null && pillarsCut && thorough) {
                    // home in the air, the bot on a tree top: down the vines, across and up a pillar is further than the search's effort goes, and "no way" was the answer
                    boolean was = lastExhausted;
                    fullPillars = true; longSearches++;
                    try { l = route(g, nav, sx, sy, sz, gx, gy, gz, range); } finally { fullPillars = false; lastExhausted = was; }
                }
            } finally { direct = false; }
            if (l != null) { l = reversible(g, nav, l, sx, sy, sz, gx, gy, gz, range, true); l.arrives = true; return l; }
            // every reachable cell of the window was looked at and none is within range: no way (not a budget that ran out)
            if (dist <= 8 || lastExhausted) { failed++; return null; }
        }
        // an intermediate goal: ~40 blocks along the line, then at angles either side
        double ux = dx / Math.max(1e-9, dist), uz = dz / Math.max(1e-9, dist);
        double len = Math.min(40, dist * 0.9);
        Leg stepOut = null;
        java.util.List<Leg> refused = new java.util.ArrayList<>();
        double[] turns = {0, 0.5, -0.5, 1.0, -1.0, 1.6, -1.6, 2.4, -2.4};   // radians
        markWalked(sx, sy, sz);
        boolean roofed = surface(g, sx, sy, sz) > sy + 1;
        for (int pass = 0; pass < 2; pass++)
        for (double a : turns) for (double f : new double[] {1.0, 0.5}) {
            double c = Math.cos(a), s = Math.sin(a);
            int tx = sx + (int) Math.round((ux * c - uz * s) * len * f), tz = sz + (int) Math.round((ux * s + uz * c) * len * f);
            if (seen.contains(col(tx, tz)) != (pass == 1)) { if (pass == 0) repeatsSkipped++; continue; }   // a column already walked through: last resort
            int ty = surface(g, tx, sy, tz);
            if (ty == Integer.MIN_VALUE) continue;
            Leg l = null;
            // under a roof (a tunnel, a cave) the way on is at the bot's own height, not on the hill above: walking only, or it digs into every hollow
            if (roofed) {
                int near = nearest(g, tx, sy, tz);
                if (near != ty) { noDig = true; try { l = route(g, nav, sx, sy, sz, tx, near, tz, 1); } finally { noDig = false; } if (l != null && l.length > 1 && (oneWayOk || cameBack(g, nav, l, sx, sy, sz))) ty = near; else l = null; }
            }
            if (l == null) l = route(g, nav, sx, sy, sz, tx, ty, tz, 1);
            if (l == null || l.length <= 1) continue;
            // no one-way pocket: from where the leg ends the start must be reachable again (a drop into a pit is a way in, not a way on)
            boolean dug = false; for (int k = 1; k < l.length; k++) if (l.move[k] == Nav.MINE) dug = true;
            if (!dug && !oneWayOk && !cameBack(g, nav, l, sx, sy, sz)) {   // (stairs dug on the way can be walked down again)
                trapsAvoided++;
                if (refused.size() < 3) refused.add(l);
                // the start may be a cell that can be left but not entered (floating at a vine, a ledge above the first step): then no leg has a way
                // back to it. Kept for when nothing better is found: the first leg whose end leads back to one of its own first steps, so it does not end in a pit
                if (stepOut == null) for (int k = 1; k <= 4 && k < l.length - 1; k++)
                    if (cameBack(g, nav, l, l.xyz[3 * k], l.xyz[3 * k + 1], l.xyz[3 * k + 2])) { stepOut = l; break; }
                continue;
            }
            l = reversible(g, nav, l, sx, sy, sz, tx, ty, tz, 1, false);
            l.arrives = false;
            last = l;
            return l;
        }
        // no walkable way back from anywhere (a ledge half way down a cliff): a leg whose way back can be dug or pillared will do
        if (stepOut == null && (mineRule != null || blocks >= 4)) for (Leg l : refused) if (cameBackWith(g, nav, l, sx, sy, sz)) { dugBacks++; l.arrives = false; last = l; return l; }
        if (stepOut != null) { stepOuts++; stepOut.arrives = false; last = stepOut; return stepOut; }
        failed++;
        return null;
    }

    /**
     * (own mining) A route from (sx,sy,sz) to the cheapest of the cells {@code cells} (x,y,z triples, n of them; those that are
     * not standable in the window are dropped); the last cell of the leg is the one reached. A leg of length 1 = already standing on one. Null if none.
     */
    public Leg planToAny(int sx, int sy, int sz, int[] cells, int n) {
        asked++;
        if (n <= 0) return null;
        marks.on();   // (powder snow is no way for the miner either: the tables say so only while a question runs)
        try { return planToAnyMarked(sx, sy, sz, cells, n); } finally { marks.off(); }
    }

    private Leg planToAnyMarked(int sx, int sy, int sz, int[] cells, int n) {
        Grid g = window(sx, sy, sz, cells[0], cells[1], cells[2]);
        if (!g.in(sx, sy, sz)) return null;
        Nav nav = navFor(g);   // (with the walker's own cost for cells beside lava)
        nav.towersOn = false; nav.gapOn = false; nav.snowOn = false; nav.mine = null;
        nav.maxFall16 = maxDrop * 16;
        IntArrayList goals = new IntArrayList();
        for (int k = 0; k < n; k++) {
            int x = cells[3 * k], y = cells[3 * k + 1], z = cells[3 * k + 2];
            if (!g.in(x, y, z) || g.stand16(x, y, z) < 0) continue;
            goals.add(g.idx(x, y, z));
        }
        if (goals.isEmpty()) { failed++; return null; }
        int sIdx = g.idx(sx, sy, sz);
        if (goals.contains(sIdx)) {
            Leg l = new Leg();
            l.length = 1; l.xyz = new int[] {sx, sy, sz}; l.move = new byte[1]; l.arrives = true;
            return l;
        }
        goals.sort((a, b) -> Integer.compare(d2(g, a, sx, sy, sz), d2(g, b, sx, sy, sz)));
        int use = Math.min(goals.size(), 48);
        nav.goalAny = java.util.Arrays.copyOf(goals.toIntArray(), use);
        int k0 = nav.goalAny[0];
        boolean ok = nav.search(sx, sy, sz, g.xOf(k0), g.yOf(k0), g.zOf(k0), budget, null);
        nav.goalAny = null;
        if (!ok) { failed++; return null; }
        Leg l = new Leg();
        l.length = nav.length;
        l.xyz = java.util.Arrays.copyOf(nav.path, 3 * nav.length);
        l.move = java.util.Arrays.copyOf(nav.move, nav.length);
        l.arrives = true;
        return l;
    }

    /** A route inside the window to within range of (gx,gy,gz). */
    /** Searches asked again without {@link #HARM}: out of budget on the way round it. */
    public long harmTaken;
    /** nav.search; when it met lava or bushes and its budget ran out (looking for a way round), once more without their cost: a way past them beats none.
     *  Not when digging: that is the dearest search (twice the budget; 3.5 s became 6.7 s in one case), and walking past them was tried before it. */
    private boolean search(Nav nav, int sx, int sy, int sz, int gx, int gy, int gz, int budget, Nav.CellRule rule) {
        nav.cellCostMet = false;
        if (nav.search(sx, sy, sz, gx, gy, gz, budget, rule)) return true;
        if (nav.exhausted || !nav.cellCostMet || nav.mine != null) return false;
        byte[] was = nav.cellCost;
        nav.cellCost = null;
        harmTaken++;
        try { return nav.search(sx, sy, sz, gx, gy, gz, budget, rule); } finally { nav.cellCost = was; }
    }

    /** Legs taken up or down towards a goal above or below the window. */
    public long heightLegs;
    /** A leg up (30, else 15 blocks) or down (18, else 9) in the goal's own column, or up to 3 beside it. */
    private Leg heightLeg(Grid g, Nav nav, int sx, int sy, int sz, int gx, int gy, int gz) {
        for (int part = 1; part <= 2; part++) {
            int ty = sy + (gy > sy ? 30 : -18) / part;
            nav.mineCost = CHEAP_MINE;
            Leg l;
            try { l = route(g, nav, sx, sy, sz, gx, ty, gz, 3); } finally { nav.mineCost = Nav.C_MINE; }
            if (l == null || l.length <= 1) continue;
            boolean dug = false; for (int k = 1; k < l.length; k++) if (l.move[k] == Nav.MINE) dug = true;
            if (!dug && !oneWayOk && !cameBack(g, nav, l, sx, sy, sz)) { trapsAvoided++; continue; }
            heightLegs++;
            l.arrives = false;
            last = l;
            return l;
        }
        return null;
    }

    /** Whether the bot can stand in cell (x,y,z) once its feet and head cells are dug free: a full floor, and what is in the two cells may be broken. */
    private boolean digStand(Grid g, int x, int y, int z) {
        if (!g.in(x, y - 1, z) || !g.in(x, y + 1, z)) return false;
        int floor = g.get(x, y - 1, z);
        if (StateInfo.colTop[floor] != 16 || StateInfo.anyTop[floor] != 16 || StateInfo.hazard[floor]) return false;
        for (int yy = y; yy <= y + 1; yy++) if (!g.passable(x, yy, z) && mineRule.ticks(x, yy, z) < 0) return false;
        return true;
    }

    /** Dig routes searched again because a step stood on a cell the route itself had broken. */
    public long dugFloors;
    /** The first step of a route that lands on a cell an earlier step of it has broken, 0 if none. */
    static int stepOnDug(int[] xyz, byte[] move, int length) {
        for (int k = 2; k < length; k++) {
            if (move[k] == Nav.SWIM || move[k] == Nav.LADDER) continue;
            for (int j = 1; j < k; j++)
                if (move[j] == Nav.MINE && WalkStairs.breaks(xyz[3 * j - 3], xyz[3 * j - 2], xyz[3 * j - 1], xyz[3 * j], xyz[3 * j + 1], xyz[3 * j + 2], xyz[3 * k], xyz[3 * k + 1] - 1, xyz[3 * k + 2])) return k;
        }
        return 0;
    }

    private boolean exactFirst;
    /** Set by the caller: near means a distance (the gather's "within 4 of home"), not a square: see {@link #near}. A chest in a wall is asked for without it. */
    public boolean round;
    /** Within range r as the gather measures it: no more than r up or down and r + 1 away. */
    public static boolean near(int dx, int dy, int dz, int r) { return Math.abs(dy) <= r && dx * dx + dy * dy + dz * dz <= (r + 1) * (r + 1); }
    /** This route: no digging / to the walk's own goal, not one on the way. */
    private boolean noDig, direct;
    /** The first pillar search ran out of effort; look for pillars in full (the last thing tried: digging leaves the blocks for the build). */
    private boolean pillarsCut, fullPillars;

    /** A route inside the window to within range of (gx,gy,gz); range 0: the very cell first, then within 2 sideways (the gather's "at home"). */
    private Leg route(Grid g, Nav nav, int sx, int sy, int sz, int gx, int gy, int gz, int range) {
        if (range != 0) return route1(g, nav, sx, sy, sz, gx, gy, gz, range);
        exactFirst = true;
        Leg l;
        try { l = route1(g, nav, sx, sy, sz, gx, gy, gz, 0); } finally { exactFirst = false; }
        return l != null ? l : route1(g, nav, sx, sy, sz, gx, gy, gz, 0);
    }

    /** The search with pillars and bridges; only moves the follower makes (walk, jump, drop, swim, ladder/vine, door or gate, pillar, bridge) and no more blocks than are carried. */
    private boolean pillars(Nav nav, int sx, int sy, int sz, int gx, int gy, int gz) {
        if (!search(nav, sx, sy, sz, gx, gy, gz, budget, pillarRule)) return false;
        for (int k = 1; k < nav.length; k++) { byte m = nav.move[k]; if (m != Nav.WALK && m != Nav.JUMP && m != Nav.DROP && m != Nav.SWIM && m != Nav.LADDER && m != Nav.GATE && m != Nav.PILLAR && m != Nav.BRIDGE) return false; }
        return nav.scaffoldMoves <= blocks - 2;
    }

    private Leg route1(Grid g, Nav nav, int sx, int sy, int sz, int gx, int gy, int gz, int range) {
        lastMineCut = false; lastExhausted = false;   // (each goal by its own search: the verdict of the one before refused the next)
        if (!g.in(sx, sy, sz)) return null;
        IntArrayList goals = new IntArrayList();
        int r = Math.max(0, range);
        // range 0 is the gather's "at home": within 2 sideways, on the cell's level or one above, never below (a raised home: the canopy top
        // beside it will do); the very cell is preferred (nearest first)
        // (range -1: that very column, for the own miner: a stance, a step of its stairs, a drop)
        int rx = r == 0 ? (exactFirst || range < 0 ? 0 : 2) : r, ylo = range < 0 ? gy - 1 : r == 0 ? gy : gy - r - 1, yhi = r == 0 ? gy + 1 : gy + r + 1;
        for (int y = ylo; y <= yhi; y++) for (int z = gz - rx; z <= gz + rx; z++) for (int x = gx - rx; x <= gx + rx; x++) {
            if (r == 0 && (x - gx) * (x - gx) + (z - gz) * (z - gz) > 6) continue;   // (the gather's "at home" is 2.5 round, not a square: a corner cell 2,2 off is not home)
            if (round && direct && r > 0 && !near(x - gx, y - gy, z - gz, r)) continue;
            if (!g.in(x, y, z) || g.stand16(x, y, z) < 0 && !(swim && g.swimCell(x, y, z))) continue;   // (a swim cell is a place to be too: a lake in the way of a far goal)
            goals.add(g.idx(x, y, z));
        }
        if (goals.isEmpty() && blocks >= 4) {
            // a goal in the air (a raised home: the cell over a pillar not built yet): the cell itself, reached by pillaring up to it
            for (int y = gy; y <= gy + 1; y++) if (g.in(gx, y, gz) && g.passable(gx, y, gz) && g.passable(gx, y + 1, gz) && pillarRule.ok(gx, y - 1, gz)) goals.add(g.idx(gx, y, gz));
        }
        if (goals.isEmpty() && mineRule != null && !noDig && r > 0) {
            // nowhere to stand as it is (a trunk whose own leaves hang at head height, solid rock): the cells to stand in once dug free, not the goal block itself
            for (int y = ylo; y <= yhi; y++) for (int z = gz - rx; z <= gz + rx; z++) for (int x = gx - rx; x <= gx + rx; x++)
                if (!(x == gx && y == gy && z == gz) && g.in(x, y, z) && digStand(g, x, y, z)) goals.add(g.idx(x, y, z));
        }
        if (goals.isEmpty()) return null;
        goals.sort((a, b) -> Integer.compare(d2(g, a, gx, gy, gz), d2(g, b, gx, gy, gz)));
        int use = Math.min(goals.size(), 64);
        nav.goalAny = java.util.Arrays.copyOf(goals.toIntArray(), use);
        int k0 = nav.goalAny[0];
        boolean ok = false;
        if (blocks >= 4 && !noDig) {
            nav.scaffoldPenalty = 30;   // a last resort next to walking round
            nav.effort = fullPillars ? 60 : 1;
            ok = pillars(nav, sx, sy, sz, g.xOf(k0), g.yOf(k0), g.zOf(k0));
            if (!ok && !nav.exhausted) pillarsCut = true;
            nav.effort = 1; nav.scaffoldPenalty = 0;
        }
        if (fullPillars && !ok) { nav.goalAny = null; return null; }
        if (!ok) ok = search(nav, sx, sy, sz, g.xOf(k0), g.yOf(k0), g.zOf(k0), budget, null);
        if (!ok && mineRule == null && direct && thorough && !nav.exhausted) {
            // the way round inside the window is longer than the search's effort (400 + 80 a block): looked for once more in full, or "no way" would be the answer
            nav.effort = 60; longSearches++;
            try { ok = search(nav, sx, sy, sz, g.xOf(k0), g.yOf(k0), g.zOf(k0), budget, null); } finally { nav.effort = 1; }
        }
        if (!ok && mineRule != null && !noDig) {
            // digging: stairs up through the hill, a shaft down; the cells it breaks are the follower's to break (a MINE step is a move whose cells are in the way)
            nav.mine = mineRule; nav.extra = cStairs; nav.effort = 60;
            java.util.List<Long> tmp = new java.util.ArrayList<>();
            for (int tries = 0; ; tries++) {
                ok = search(nav, sx, sy, sz, g.xOf(k0), g.yOf(k0), g.zOf(k0), budget * 2, null);
                int b = ok ? stepOnDug(nav.path, nav.move, nav.length) : 0;
                if (b == 0) break;
                // (a step onto a cell the route broke before, let through because the route to it changed later: without that step, again)
                ok = false;
                if (tries == 4) break;
                long e = Nav.edge(g.idx(nav.path[3 * b - 3], nav.path[3 * b - 2], nav.path[3 * b - 1]), g.idx(nav.path[3 * b], nav.path[3 * b + 1], nav.path[3 * b + 2]));
                if (nav.blockedEdges.add(e)) tmp.add(e);
                dugFloors++;
            }
            for (long e : tmp) nav.blockedEdges.remove(e);
            for (int k = 1; k < nav.length && ok; k++) { byte m = nav.move[k]; if (m != Nav.WALK && m != Nav.JUMP && m != Nav.DROP && m != Nav.SWIM && m != Nav.LADDER && m != Nav.GATE && m != Nav.MINE) ok = false; }
            if (System.getProperty("walkplan.debug") != null) System.out.println("mine stage ok=" + ok + " exhausted=" + nav.exhausted + " expanded=" + nav.expanded + " len=" + nav.length);
            nav.mine = null; nav.extra = null; nav.effort = 1;
            lastMineCut = !ok && !nav.exhausted;
        }
        nav.goalAny = null;
        lastExhausted = !ok && (nav.exhausted || nav.expanded < budget / 4);   // (the search ended with budget to spare: the open list ran dry)
        if (!ok) return null;
        Leg l = new Leg();
        l.length = nav.length;
        l.xyz = java.util.Arrays.copyOf(nav.path, 3 * nav.length);
        l.move = java.util.Arrays.copyOf(nav.move, nav.length);
        return l;
    }

    /**
     * Memory against bouncing: the 16 x 16 columns the legs towards the current goal have passed through. From each new spot
     * another angle came out first, so the walker swung between two detours for minutes (a lake; the wall in WalkPlanPriorArtTest).
     * An intermediate goal in a column already walked through is taken only when no other one works. {@link #newGoal} forgets them.
     * A leg counts as walked only as far as the bot got (its cell nearest to where the next leg starts): a leg cut short after two steps must
     * not turn the next one away from the goal.
     */
    private final IntOpenHashSet seen = new IntOpenHashSet();
    public long repeatsSkipped;
    private Leg last;
    public void newGoal() { seen.clear(); last = null; }
    private static int col(int x, int z) { return ((x >> 4) & 0xffff) << 16 | ((z >> 4) & 0xffff); }
    private void markWalked(int sx, int sy, int sz) {
        Leg l = last;
        last = null;
        if (l != null) {
            int at = 0, best = Integer.MAX_VALUE;
            for (int i = 0; i < l.length; i++) {
                int dx = l.xyz[3 * i] - sx, dy = l.xyz[3 * i + 1] - sy, dz = l.xyz[3 * i + 2] - sz, d = dx * dx + dy * dy + dz * dz;
                if (d < best) { best = d; at = i; }
            }
            for (int i = 0; i <= at; i++) seen.add(col(l.xyz[3 * i], l.xyz[3 * i + 2]));
        }
        seen.add(col(sx, sz));
    }

    public long trapsAvoided;
    /** Legs taken although the start itself cannot be entered again (their end leads back to the first steps). */
    public long stepOuts;
    /** Legs taken because their way back can be dug or pillared, when none had one to walk. */
    public long dugBacks;

    /** A leg with a drop of 2+ blocks that cannot be walked back (and not pillared or dug back either) is a one-way trip: a leg with drops of 1 is looked for instead. */
    private Leg reversible(Grid g, Nav nav, Leg l, int sx, int sy, int sz, int gx, int gy, int gz, int range, boolean arrives) {
        boolean deep = false;
        for (int k = 1; k < l.length; k++) if (l.move[k] == Nav.DROP && l.xyz[3 * (k - 1) + 1] - l.xyz[3 * k + 1] >= 2) deep = true;
        if (!deep) return l;
        if (cameBack(g, nav, l, sx, sy, sz) || cameBackWith(g, nav, l, sx, sy, sz)) return l;
        int was = maxDrop; maxDrop = 1; nav.maxFall16 = 16;
        Leg alt = arrives ? route(g, nav, sx, sy, sz, gx, gy, gz, range) : route(g, nav, sx, sy, sz, gx, gy, gz, 1);
        maxDrop = was; nav.maxFall16 = was * 16;
        oneWayAvoided += alt != null ? 1 : 0;
        return alt != null ? alt : l;
    }
    public long oneWayAvoided;

    /** The way back with the bot's other means (carried blocks to pillar, digging) when the plain walk back fails. */
    private boolean cameBackWith(Grid g, Nav nav, Leg l, int sx, int sy, int sz) {
        nav.goalAny = null; nav.cellCost = null;
        boolean ok = false;
        if (blocks >= 4) { nav.scaffoldPenalty = 30; ok = search(nav, l.endX(), l.endY(), l.endZ(), sx, sy, sz, budget, pillarRule); nav.scaffoldPenalty = 0;
            // (with the blocks that are left after the way out)
            int out = 0; for (int k = 1; k < l.length; k++) if (l.move[k] == Nav.PILLAR || l.move[k] == Nav.BRIDGE) out++;
            if (ok && nav.scaffoldMoves > blocks - 2 - out) ok = false;
        }
        if (!ok && mineRule != null) { nav.mine = mineRule; nav.extra = cStairs; nav.effort = 60; ok = search(nav, l.endX(), l.endY(), l.endZ(), sx, sy, sz, budget * 2, null); nav.mine = null; nav.extra = null; nav.effort = 1; }
        nav.cellCost = cHarm;
        return ok;
    }

    /** Whether the cell the leg ends in has a way back to (sx,sy,sz) in the window. */
    private boolean cameBack(Grid g, Nav nav, Leg l, int sx, int sy, int sz) {
        nav.goalAny = null;
        // (whether there is a way back, not which: past lava will do)
        nav.cellCost = null;
        try { return nav.search(l.endX(), l.endY(), l.endZ(), sx, sy, sz, budget, null); } finally { nav.cellCost = cHarm; }
    }

    /** The y of the highest standable cell in column (x,z) of the window near height yRef, or MIN_VALUE. */
    private int surface(Grid g, int x, int yRef, int z) {
        for (int y = yRef + up() - 2; y >= yRef - down() + 1; y--) if (g.in(x, y, z) && (g.stand16(x, y, z) >= 0 || swim && g.swimCell(x, y, z))) return y;
        return Integer.MIN_VALUE;
    }

    /** The cell of column (x,z) one can stand in that is nearest to height yRef. */
    private int nearest(Grid g, int x, int yRef, int z) {
        for (int d = 0; d < up(); d++) for (int s = 1; s >= (d == 0 ? 1 : -1); s -= 2) { int y = yRef + s * d; if (g.in(x, y, z) && (g.stand16(x, y, z) >= 0 || swim && g.swimCell(x, y, z))) return y; }
        return Integer.MIN_VALUE;
    }

    private static int d2(Grid g, int i, int gx, int gy, int gz) {
        int dx = g.xOf(i) - gx, dy = g.yOf(i) - gy, dz = g.zOf(i) - gz;
        return dx * dx + 4 * dy * dy + dz * dz;
    }

    /** The window: 96 x (DOWN + UP) x 96 around the start, shifted towards the goal up to a quarter of its width. */
    /** The caller's clock (ticks): a window read less than {@link #cacheTicks} ago at the same place is used again (replans of
     *  the same walk read the world once, not every time: 590,000 cells and a new route search's arrays). */
    public long now;
    public int cacheTicks = 40;
    /** The world changed by the bot itself (a block placed or broken): the next plan reads it again. */
    public void invalidate() { cGrid = null; cNav = null; cStairs = null; cNavGrid = null; }
    private Grid cGrid;
    private Nav cNav;
    /** Per cell of cGrid what entering it costs extra ({@link #HARM}); null when nothing in it does. */
    private byte[] cHarm;
    private long cAt = Long.MIN_VALUE;
    public long windowsRead, windowsReused;

    /** The route search for window g: the cached one when g is the cached window, with this search's settings reset. */
    private Nav navFor(Grid g) {
        if (cNav == null || cNavGrid != g) { cNav = new Nav(g, new IntOpenHashSet()); cStairs = new WalkStairs(); cNavGrid = g; }
        Nav nav = cNav;
        nav.blockedEdges.clear(); nav.goalAny = null; nav.mine = null; nav.extra = null; nav.effort = 1; nav.scaffoldPenalty = 0; nav.mineCost = Nav.C_MINE; nav.throughGates = false; nav.cellCost = cHarm; nav.startH = -1;
        return nav;
    }
    private Grid cNavGrid;
    /** The stairs dug through rock for cNav's searches (its notes are per cell of that search's window). */
    private WalkStairs cStairs;

    /** The window lies round the start, not towards the goal: several near goals tried from one place then share one reading of the world. */
    public boolean roundStart;

    private Grid window(int sx, int sy, int sz, int gx, int gy, int gz) {
        if (roundStart) { gx = sx; gz = sz; }
        int cx = sx + clamp(gx - sx, -HALF / 2, HALF / 2), cz = sz + clamp(gz - sz, -HALF / 2, HALF / 2);
        int x0 = cx - HALF, z0 = cz - HALF, n = 2 * HALF, ny = down() + up();
        // a goal near by but below the window (from a tree top to the ground 29 down: every plan NO LEG): the window slides down to it, as
        // far as keeps the start and its head room inside. Not for the own miner's questions: one window for all of them
        boolean slide = !roundStart && gy < sy - DOWN + 4 && Math.max(Math.abs(gx - sx), Math.abs(gz - sz)) <= HALF - 8;
        int y0 = slide ? Math.min(sy - down(), Math.max(gy - 4, sy - (ny - 6))) : sy - down();
        if (cGrid != null && Math.abs(cGrid.x0 - x0) <= 4 && Math.abs(cGrid.y0 - y0) <= 2 && Math.abs(cGrid.z0 - z0) <= 4 && cGrid.swimOn == swim && now - cAt <= cacheTicks && cGrid.in(sx, sy, sz)) { windowsReused++; return cGrid; }
        windowsRead++;
        // the box the grid wants to hold: the start cell
        Grid g = new Grid(sx, sy, sz, 1, 1, 1, new char[1], x0, y0, z0, n, n, ny, 1, false);
        g.swimOn = swim;
        char[] cur = g.cur;
        byte[] harm = null;
        for (int y = 0; y < ny; y++) for (int z = 0; z < n; z++) for (int x = 0; x < n; x++) {
            int i = (y * n + z) * n + x, s = w.get(x0 + x, y0 + y, z0 + z);
            cur[i] = (char) s;
            if (!marks.alarm[s] && !marks.thorns[s]) continue;
            if (harm == null) harm = new byte[cur.length];
            if (marks.thorns[s]) { harm[i] = HARM; if (y > 0) harm[i - n * n] = HARM; continue; }
            // the cells whose alarm box holds this one: 3 below to 1 above (over more of the same all but the top level is done already)
            int lo = y > 0 && marks.alarm[cur[i - n * n]] ? y + 1 : Math.max(0, y - 3);
            for (int yy = lo; yy <= Math.min(ny - 1, y + 1); yy++) for (int zz = Math.max(0, z - 1); zz <= Math.min(n - 1, z + 1); zz++)
                for (int xx = Math.max(0, x - 1); xx <= Math.min(n - 1, x + 1); xx++) harm[(yy * n + zz) * n + xx] = HARM;
        }
        // under the window is the real world, not the builder's ground: its lowest layer looked like a floor, and a leg down ended over a cave
        g.outside = (x, y, z) -> y < y0 ? w.get(x, y, z) : 0;
        cHarm = harm; cGrid = g; cAt = now; cNav = null; cStairs = null; cNavGrid = null;
        return g;
    }

    private static int clamp(int v, int lo, int hi) { return v < lo ? lo : v > hi ? hi : v; }
}
