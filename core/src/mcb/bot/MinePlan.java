package mcb.bot;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntPredicate;
import mcb.build.StateInfo;

/**
 * (own mining) Which block to break next and where to stand to break it. Nothing here knows
 * Minecraft: the world is a state lookup ({@link WalkPlan.World}), as for {@link WalkPlan}.
 *
 * <p>A candidate is a block of a wanted kind inside the box round the player, not in the leave-alone set (the base's blocks), with no
 * liquid next to it (lava or water would run into the hole) and room to be reached: at least one stance, a cell the player can stand in
 * with the block one cell sideways (diagonals too) and 2 below to 1 above the feet; never on top of the block itself (the break would drop the
 * player). The stance is next to the block so the drop lands within pick-up reach. The vanilla server accepts a break within interaction
 * range whatever the player faces ({@code AimFree}), so no line of sight is asked for. The nearest candidates' stances go to one route
 * search ({@link WalkPlan#planToAny}); the route's last cell says which block it is.
 */
public final class MinePlan {
    /** One block to break, the cell to stand in, and the way there (a leg of length 1 = already there). */
    public static final class Target {
        public int bx, by, bz, sx, sy, sz;
        public WalkPlan.Leg leg;
        /** Candidates looked at / with a stance. */
        public int candidates, withStance;
    }

    /** The blocks to leave alone (the base's own, ones given up on). */
    public interface Skip { boolean skip(int x, int y, int z); }

    public int radius = 24, up = 10, down = 12, maxCandidates = 40;
    /** When no stance can be reached: also a block beside the player (or over it) up to this many above the feet, taken from where it stands; below 3 = off. */
    public int reachUp = 0;
    /** Route searches one {@link #find} may spend (1 where only a block in reach is of use). */
    public int maxRoutes = 3;
    /** Standing on the block itself is a stance when, after the break, the feet (in the block's cell) stay at or above this height: the drop then lands at the
     *  feet (Baritone's way on flat ground). MIN_VALUE = any height; MAX_VALUE = never. */
    public int minFeetY = Integer.MAX_VALUE;
    /** A straight shaft down beside the block (Baritone's way: fewer cells than stairs) when the block is in a neighbouring column at most this
     *  many below the feet; 0 = stairs only. Only where something else gets the bot out again (Baritone's walk home climbs). */
    public int shaftMax = 0;
    /** Blocks lower than this are not candidates for {@link #find} (the miner does not walk downhill away from a build on a hill: the walk home
     *  then has to climb back; seen: 7 blocks below the box after a top-up). MIN_VALUE = any height. */
    public int minY = Integer.MIN_VALUE;
    /** For exposed blocks more than 3 to the side of the player or 2 up or down: not below this (nobody walks down a hill for one; the walls of its own hole do count, down to minY). */
    public int farMinY = Integer.MIN_VALUE;
    /**
     * The cells the miner opened in this step, null for none: from one of those a near block counts down to minY (the walls of its own hole), from any other cell only
     * down to farMinY. One staircase of one step used to be enough for all blocks near the player: exposed stones then led it down a ravine into water.
     */
    public Skip ownCell;
    /** Counters for the notes: searches, none found, candidates dropped for liquid / skip. */
    public long searches, none, liquidSkipped, skipped, notLowest;
    /** Of the last find: candidates, stance cells, and why it found nothing (for the notes). */
    public int lastCands, lastStances;
    public String lastWhy = "";
    private final WalkPlan.World w;
    private final WalkPlan walk;

    public MinePlan(WalkPlan.World w, WalkPlan walk) { this.w = w; this.walk = walk; }

    /** The nearest block of a wanted kind that can be reached, or null (none in the box, or no way to a stance). */
    public Target find(int px, int py, int pz, IntPredicate wanted, Skip skip) {
        walk.invalidate();   // (what the miner itself broke since the walker last looked)
        searches++;
        lastStances = 0; lastWhy = "";
        final int wd = 2 * radius + 1, x0 = px - radius, y0 = py - down, z0 = pz - radius;
        long[] near = new long[256]; int total = 0;   // distance, then the place in the box (so equal distances keep the box's order)
        for (int y = Math.max(y0, minY); y <= py + up; y++) for (int z = z0; z <= pz + radius; z++) for (int x = x0; x <= px + radius; x++) {
            if (!wanted.test(w.get(x, y, z))) continue;
            int dx = x - px, dy = y - py, dz = z - pz;
            if (y < farMinY && (ownCell == null || Math.abs(dx) > 3 || Math.abs(dz) > 3 || Math.abs(dy) > 2)) continue;
            if (total == near.length) near = java.util.Arrays.copyOf(near, 2 * total);
            near[total++] = (long) (dx * dx + 4 * dy * dy + dz * dz) << 32 | ((y - y0) * wd + z - z0) * wd + x - x0;
        }
        java.util.Arrays.sort(near, 0, total);
        room = new byte[(wd + 2) * (wd + 2) * (up + down + 5)]; rx = x0 - 1; ry = y0 - 2; rz = z0 - 1; rw = wd + 2;
        int seen = 0, routes = 0, next = 0;
        int[][] batch = new int[maxCandidates][];
        int[] cells = new int[3 * maxCandidates * 32], owner = new int[maxCandidates * 32];
        int[] first = null;
        // the nearest maxCandidates first; the next ones only when none of those has a stance that can be reached (at the bottom of a hole the nearest are
        // all buried; a closed pocket in the ground has stances nobody gets to)
        while (next < total && routes < maxRoutes) {
            boolean more = next > 0;
            int n = 0;
            for (; next < total && n < maxCandidates; next++) {
                int at = (int) near[next], x = at % wd + x0, z = at / wd % wd + z0, y = at / wd / wd + y0;
                if (more && !anyRoom(x, y, z)) continue;   // (cheap, so the leave-alone rules are not asked about thousands of buried ones)
                if (skip != null && skip.skip(x, y, z)) { skipped++; continue; }
                if (liquidNear(x, y, z)) { liquidSkipped++; continue; }
                if (holdsFalling(x, y, z)) continue;
                // bottom first: with one of the kind right under it, take that one first (a trunk broken from the top drops its logs onto the stub, out of reach)
                // (not when the one under it is below the feet: left there it is the floor the upper drops land on, at the feet; taken first, the column
                // empties into a hole below the feet: a trunk on a slope, 8 breaks for 3 logs)
                if (y - 1 >= py && wanted.test(w.get(x, y - 1, z)) && (skip == null || !skip.skip(x, y - 1, z)) && !liquidNear(x, y - 1, z) && openSide(x, y - 1, z)) { notLowest++; continue; }
                batch[n++] = new int[] {x, y, z};
            }
            seen += n;
            if (n == 0) break;
            if (first == null) first = batch[0];
            int m = 0;
            // pass 1: stances where the block is at the feet or higher (its drop lands at the feet), and standing on it (a drop of one, onto the drop);
            // pass 2, only if none: stances one above the block (its drop falls into the hole, out of pick-up reach)
            for (int pass = 1; pass <= 2 && m == 0; pass++) for (int c = 0; c < n; c++) {
                int[] b = batch[c];
                if (pass == 1 && minFeetY != Integer.MAX_VALUE && b[1] >= minFeetY && room(b[0], b[1] + 1, b[2])) {
                    int fl = w.get(b[0], b[1] - 1, b[2]);
                    if (tooDeepFrom(b[1], b[0], b[1] + 1, b[2])) continue;
                    if (!StateInfo.walkThrough[fl] && !liquid(fl)) { cells[3 * m] = b[0]; cells[3 * m + 1] = b[1] + 1; cells[3 * m + 2] = b[2]; owner[m] = c; m++; }
                }
                for (int dy = -2; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) {
                    // straight under it (feet two below, the head in the cell under it): its drop falls onto the player, as in a trunk whose bottom log
                    // is gone (Baritone stands in the trunk). Not under a block that falls (sand, gravel); above it: only as the stand-on stance
                    if (dx == 0 && dz == 0 && (dy != -2 || StateInfo.gravity[w.get(b[0], b[1], b[2])])) continue;
                    if ((pass == 1) != (dy <= 0)) continue;
                    int sx = b[0] + dx, sy = b[1] + dy, sz = b[2] + dz;
                    if (!room(sx, sy, sz) || tooDeepFrom(b[1], sx, sy, sz)) continue;
                    cells[3 * m] = sx; cells[3 * m + 1] = sy; cells[3 * m + 2] = sz; owner[m] = c; m++;
                }
            }
            lastStances += m;
            if (m == 0) continue;
            WalkPlan.Leg leg = walk.planToAny(px, py, pz, cells, m);
            if (leg == null) { routes++; continue; }
            int ex = leg.endX(), ey = leg.endY(), ez = leg.endZ();
            // the block: the nearest candidate that has the reached cell as a stance
            for (int k = 0; k < m; k++) {
                if (cells[3 * k] != ex || cells[3 * k + 1] != ey || cells[3 * k + 2] != ez) continue;
                int[] b = batch[owner[k]];
                Target t = new Target();
                t.bx = b[0]; t.by = b[1]; t.bz = b[2]; t.sx = ex; t.sy = ey; t.sz = ez; t.leg = leg;
                t.candidates = total; t.withStance = seen;
                lastCands = seen;
                return t;
            }
            routes++;
        }
        for (int dy = 3; dy <= reachUp; dy++) for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) {
            int x = px + dx, y = py + dy, z = pz + dz;
            if (!wanted.test(w.get(x, y, z)) || skip != null && skip.skip(x, y, z) || liquidNear(x, y, z) || holdsFalling(x, y, z) || StateInfo.gravity[w.get(x, y, z)]) continue;
            boolean clear = true;   // (the cells under it, from the player's eyes up: seen from here, and its drop comes down)
            for (int k = 2; k < dy; k++) clear &= StateInfo.walkThrough[w.get(x, py + k, z)];
            if (!clear) continue;
            WalkPlan.Leg here = walk.planToAny(px, py, pz, new int[] {px, py, pz}, 1);
            if (here == null) break;
            Target t = new Target();
            t.bx = x; t.by = y; t.bz = z; t.sx = px; t.sy = py; t.sz = pz; t.leg = here;
            t.candidates = total; t.withStance = seen; lastCands = seen;
            return t;
        }
        none++; lastCands = seen;
        if (first == null) lastWhy = "no block of the kind";
        else if (lastStances > 0) lastWhy = "no route to " + lastStances + " stances of " + total + " blocks";
        else {   // the first candidate's surroundings, for the notes
            StringBuilder sb = new StringBuilder("no stance (" + total + " blocks) first " + first[0] + "," + first[1] + "," + first[2] + "=" + StateInfo.name(w.get(first[0], first[1], first[2])) + ":");
            for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) if (dx != 0 || dz != 0)
                sb.append(' ').append(StateInfo.name(w.get(first[0] + dx, first[1], first[2] + dz))).append('/').append(StateInfo.name(w.get(first[0] + dx, first[1] + 1, first[2] + dz)));
            lastWhy = sb.toString();
        }
        return null;
    }

    /** A block at height y below farMinY, and the stance is not a cell the miner opened itself. */
    private boolean tooDeepFrom(int y, int sx, int sy, int sz) { return y < farMinY && (ownCell == null || !ownCell.skip(sx, sy, sz)); }

    /** {@link #roomToStand} remembered for one find (0 = not asked yet, 1 = room, 2 = none): the stances of neighbouring blocks are the same cells. */
    private byte[] room = new byte[0];
    private int rx, ry, rz, rw;
    private boolean room(int x, int y, int z) {
        int i = ((y - ry) * rw + z - rz) * rw + x - rx;
        if (room[i] == 0) room[i] = (byte) (roomToStand(x, y, z) ? 1 : 2);
        return room[i] == 1;
    }

    /** Some cell around the block could be a stance (all of {@link #find}'s passes). */
    private boolean anyRoom(int x, int y, int z) {
        for (int dy = -2; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) if (room(x + dx, y + dy, z + dz)) return true;
        return false;
    }

    /** For a shaft: the shallowest wanted block in the 8 columns round the feet, at most {@link #shaftMax} below, no liquid beside it; null if none. */
    public int[] findShaft(int px, int py, int pz, IntPredicate wanted, Skip skip) {
        if (shaftMax <= 0) return null;
        for (int d = 1; d <= shaftMax; d++) for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) {
            if (dx == 0 && dz == 0) continue;
            int x = px + dx, y = py - d, z = pz + dz;
            if (y < minY) return null;   // (deeper only gets worse)
            if (!wanted.test(w.get(x, y, z)) || (skip != null && skip.skip(x, y, z)) || liquidNear(x, y, z) || holdsFalling(x, y, z)) continue;
            return new int[] {x, y, z};
        }
        return null;
    }

    /** A block to tunnel to: the nearest wanted block (exposed or not) with no liquid beside it; at most 14 below and 1 above (stairs only go down), 16 sideways. Null if none. */
    public int[] findBuried(int px, int py, int pz, IntPredicate wanted, Skip skip) {
        int best = Integer.MAX_VALUE; int[] out = null;
        for (int y = py - 14; y <= py + 1; y++) for (int z = pz - 16; z <= pz + 16; z++) for (int x = px - 16; x <= px + 16; x++) {
            if (y < minY) continue;   // (in the search, not after it: else the best is a block too deep and the ones sideways are never seen)
            if (!wanted.test(w.get(x, y, z))) continue;
            // the stairs it takes: a step goes one sideways and at most one down, and ends beside the block with it at the feet. Of those with equally many
            // steps, one that far to the side: straight below, the stairs would have to turn back under themselves
            int h = Math.abs(x - px) + Math.abs(z - pz), down = Math.max(0, py - y);
            int d = 100 * Math.max(h - 1, down) + 2 * Math.abs(h - 1 - down) + (x != px && z != pz ? 1 : 0);
            if (d >= best || skip != null && skip.skip(x, y, z) || liquidNear(x, y, z) || holdsFalling(x, y, z)) continue;
            best = d; out = new int[] {x, y, z};
        }
        return out;
    }

    /** A cell to start a staircase from ({@link #tunnelStart}); leg null: no plain walk there. */
    public static final class Start {
        public int x, y, z, steps;
        /** The buried block its staircase goes to. */
        public int bx, by, bz;
        public WalkPlan.Leg leg;
        /** The player's feet are in the cell itself (the next cell may have no staircase: that is why it moves). */
        public boolean at(int px, int py, int pz) { return px == x && py == y && pz == z; }
    }

    /**
     * Where to go when no staircase holds from the player's own cell (up in a tree; on a strip between water and the build): the nearest ground cells
     * within 8, at most 9 below and 2 above, from which one of at most {@code maxSteps} steps reaches a wanted block at most {@code depth} below that
     * cell and not below {@code lowest}. The first four that do are asked for a walk; without one the nearest is returned with no leg (a walker that digs may get there). Null if none.
     */
    public Start tunnelStart(int px, int py, int pz, IntPredicate wanted, IntPredicate ground, IntPredicate diggable, Skip skip, int depth, int maxSteps, int lowest) {
        walk.invalidate();
        long[] near = new long[64]; int n = 0;
        for (int y = py - 9; y <= py + 2; y++) for (int z = pz - 8; z <= pz + 8; z++) for (int x = px - 8; x <= px + 8; x++) {
            if (x == px && y == py && z == pz || !ground.test(w.get(x, y - 1, z)) || !roomToStand(x, y, z)) continue;
            int dx = x - px, dy = y - py, dz = z - pz;
            if (n == near.length) near = java.util.Arrays.copyOf(near, 2 * n);
            near[n++] = (long) (dx * dx + dy * dy + dz * dz) << 32 | ((y - py + 9) * 17 + dz + 8) * 17 + dx + 8;
        }
        java.util.Arrays.sort(near, 0, n);
        int keep = minY, found = 0;
        int[] cells = new int[12], steps = new int[4], blocks = new int[12];
        try {
            for (int i = 0; i < Math.min(n, 40) && found < 4; i++) {
                int at = (int) near[i], x = at % 17 + px - 8, z = at / 17 % 17 + pz - 8, y = at / 289 + py - 9;
                minY = Math.max(y - depth, lowest);
                int[] b = findBuried(x, y, z, wanted, skip);
                Tunnel t = b == null ? null : tunnelPath(x, y, z, b[0], b[1], b[2], diggable, skip);
                if (t == null || t.steps > maxSteps) continue;
                cells[3 * found] = x; cells[3 * found + 1] = y; cells[3 * found + 2] = z;
                System.arraycopy(b, 0, blocks, 3 * found, 3); steps[found++] = t.steps;
            }
        } finally { minY = keep; }
        if (found == 0) return null;
        Start o = new Start();
        o.leg = walk.planToAny(px, py, pz, cells, found);
        int k = 0;
        if (o.leg != null) while (k < found - 1 && (cells[3 * k] != o.leg.endX() || cells[3 * k + 1] != o.leg.endY() || cells[3 * k + 2] != o.leg.endZ())) k++;
        o.x = cells[3 * k]; o.y = cells[3 * k + 1]; o.z = cells[3 * k + 2]; o.steps = steps[k];
        o.bx = blocks[3 * k]; o.by = blocks[3 * k + 1]; o.bz = blocks[3 * k + 2];
        return o;
    }

    /** A planned staircase: feet cells from the start (first) to a stance beside the block, and the cells to break, in order. */
    public static final class Tunnel {
        public int[] feet;   // x,y,z triples
        public int[] dig;    // x,y,z triples
        public int steps, digCount;
        /** For each step, how many of the dig cells (counted from the start) are done when it is: the cells of step k are dig[3*stepEnd[k-1] .. 3*stepEnd[k]). */
        public int[] stepEnd = new int[32];
        /** What the stairs stand on, the start included (none for a shaft, which is no way back anyway): mined away, they cannot be walked up again. */
        public List<int[]> floors() {
            List<int[]> l = new ArrayList<>();
            if (steps > 0 && feet[0] == feet[3 * steps] && feet[2] == feet[3 * steps + 2]) return l;
            for (int k = 0; k <= steps; k++) l.add(new int[] {feet[3 * k], feet[3 * k + 1] - 1, feet[3 * k + 2]});
            return l;
        }
        public int endX() { return feet[3 * steps]; }
        public int endY() { return feet[3 * steps + 1]; }
        public int endZ() { return feet[3 * steps + 2]; }
    }

    /**
     * A staircase to a stance beside the buried block (bx,by,bz), planned whole against the world as it is now, so the way back is the same
     * stairs (each step is one cell sideways and at most one down: a legal walk, and a one-block jump back up). Per step from feet cell F in a
     * direction d: break the head cell F+d+up, the cell F+d and, going down, the step cell F+d-up; the step needs a solid floor that the path
     * does not dig. Only {@code diggable} states are dug (natural ground: the caller says), none in {@code skip}, none with liquid in or
     * beside it, and no gravity block above the head cell (it would fall in). Direction: along the axis towards the block, else the other
     * axis, else away along it (the first that holds). Null when no staircase holds within 30 steps.
     */
    public Tunnel tunnelPath(int px, int py, int pz, int bx, int by, int bz, IntPredicate diggable, Skip skip) {
        Tunnel sh = shaft(px, py, pz, bx, by, bz, diggable, skip);
        if (sh != null) return sh;
        Tunnel st = stairs(px, py, pz, bx, by, bz, diggable, skip);
        if (st != null && st.steps <= WIND) return st;
        Tunnel wi = winding(px, py, pz, bx, by, bz, diggable, skip);
        return wi != null ? wi : st;
    }

    /** The shaft: the cells under the feet, one per step, down to the block's level (it is then at the feet, beside); null if it does not hold. */
    Tunnel shaft(int px, int py, int pz, int bx, int by, int bz, IntPredicate diggable, Skip skip) {
        int depth = py - by;
        if (shaftMax <= 0 || depth < 1 || depth > shaftMax) return null;
        if (Math.abs(bx - px) > 1 || Math.abs(bz - pz) > 1 || (bx == px && bz == pz)) return null;
        Tunnel t = new Tunnel();
        t.steps = depth; t.digCount = 0;
        t.feet = new int[3 * (depth + 1)]; t.dig = new int[3 * depth];
        t.feet[0] = px; t.feet[1] = py; t.feet[2] = pz;
        for (int k = 1; k <= depth; k++) {
            int y = py - k, s = w.get(px, y, pz);
            if (liquid(s) || liquidNear(px, y, pz)) return null;
            if (!StateInfo.walkThrough[s]) {
                if (!diggable.test(s) || (skip != null && skip.skip(px, y, pz))) return null;
                t.dig[3 * t.digCount] = px; t.dig[3 * t.digCount + 1] = y; t.dig[3 * t.digCount + 2] = pz; t.digCount++;
            }
            t.feet[3 * k] = px; t.feet[3 * k + 1] = y; t.feet[3 * k + 2] = pz;
            t.stepEnd[k - 1] = t.digCount;
        }
        int floor = w.get(px, by - 1, pz);
        if (StateInfo.walkThrough[floor] || liquid(floor)) return null;
        t.dig = java.util.Arrays.copyOf(t.dig, 3 * t.digCount);
        return t;
    }

    private Tunnel stairs(int px, int py, int pz, int bx, int by, int bz, IntPredicate diggable, Skip skip) {
        int[] feet = new int[3 * 32], dig = new int[3 * 32 * 3], stepEnd = new int[32];
        feet[0] = px; feet[1] = py; feet[2] = pz;
        int steps = 0, nd = 0;
        java.util.HashSet<Long> visited = new java.util.HashSet<>();
        visited.add(key(px, py, pz));
        java.util.HashSet<Long> floors = new java.util.HashSet<>();   // what the steps so far stand on: dug away, the stairs are no way back
        floors.add(key(px, py - 1, pz));
        int fx = px, fy = py, fz = pz;
        while (!tunnelStance(fx, fy, fz, bx, by, bz)) {
            if (steps >= 30) return null;
            if (by > fy + 1) return null;   // (the block is above: not a tunnel for stairs)
            int dx = bx - fx, dz = bz - fz;
            boolean down = fy > by;   // (down to the block's own level: then it is at the feet)
            int[][] dirs = orderedDirs(dx, dz);
            boolean ok = false;
            for (int[] d : dirs) {
                int nx = fx + d[0], nz = fz + d[1], ny = down ? fy - 1 : fy;
                if (visited.contains(key(nx, ny, nz))) continue;
                if (nx == bx && nz == bz && (ny == by || ny + 1 == by || fy + 1 == by)) continue;   // (not through the block itself)
                int[] cells = down ? new int[] {nx, fy + 1, nz, nx, fy, nz, nx, fy - 1, nz} : new int[] {nx, fy + 1, nz, nx, fy, nz};
                if (!stepOk(cells, nx, ny, nz, diggable, skip)) continue;
                if (nx == bx && nz == bz && ny - 1 == by) continue;   // (it would stand on the block it came for)
                boolean cutsStairs = false;
                for (int k = 0; k < cells.length; k += 3) cutsStairs |= floors.contains(key(cells[k], cells[k + 1], cells[k + 2]));
                if (cutsStairs) continue;
                for (int k = 0; k < cells.length; k += 3) {
                    int s = w.get(cells[k], cells[k + 1], cells[k + 2]);
                    if (!StateInfo.walkThrough[s]) { dig[nd++] = cells[k]; dig[nd++] = cells[k + 1]; dig[nd++] = cells[k + 2]; }
                }
                steps++;
                stepEnd[steps - 1] = nd / 3;
                fx = nx; fy = ny; fz = nz;
                feet[3 * steps] = fx; feet[3 * steps + 1] = fy; feet[3 * steps + 2] = fz;
                visited.add(key(fx, fy, fz)); floors.add(key(fx, fy - 1, fz));
                ok = true;
                break;
            }
            if (!ok) return null;
            if (nd + 9 > dig.length) return null;
        }
        Tunnel t = new Tunnel();
        t.steps = steps; t.digCount = nd / 3; t.stepEnd = stepEnd;
        t.feet = java.util.Arrays.copyOf(feet, 3 * (steps + 1));
        t.dig = java.util.Arrays.copyOf(dig, nd);
        return t;
    }

    private static final int WIND = 8;
    private int windLeft;

    /** Stairs of at most {@link #WIND} steps in any turns, the fewest steps first, with the rules of {@link #stairs}: for a block (nearly) straight below, where the greedy ones walk past it. */
    private Tunnel winding(int px, int py, int pz, int bx, int by, int bz, IntPredicate diggable, Skip skip) {
        int[] feet = new int[3 * (WIND + 1)];
        feet[0] = px; feet[1] = py; feet[2] = pz;
        windLeft = 4000;   // (steps looked at: a few ms at worst)
        for (int most = 1; most <= WIND; most++) {
            int n = wind(feet, 0, most, bx, by, bz, diggable, skip);
            if (n < 0) continue;
            Tunnel t = new Tunnel();
            t.steps = n; t.feet = java.util.Arrays.copyOf(feet, 3 * (n + 1));
            int[] dig = new int[9 * n]; int nd = 0;
            for (int k = 0; k < n; k++) {
                int nx = feet[3 * k + 3], ny = feet[3 * k + 4], nz = feet[3 * k + 5];
                for (int y = feet[3 * k + 1] + 1; y >= ny; y--) if (!StateInfo.walkThrough[w.get(nx, y, nz)] && !dug(feet, k, nx, y, nz)) { dig[nd++] = nx; dig[nd++] = y; dig[nd++] = nz; }
                t.stepEnd[k] = nd / 3;
            }
            t.dig = java.util.Arrays.copyOf(dig, nd); t.digCount = nd / 3;
            return t;
        }
        return null;
    }

    /** The steps up to number k have dug (or passed) this cell. */
    private static boolean dug(int[] feet, int k, int x, int y, int z) {
        for (int i = 1; i <= k; i++) if (feet[3 * i] == x && feet[3 * i + 2] == z && y >= feet[3 * i + 1] && y <= feet[3 * i - 2] + 1) return true;
        return false;
    }

    /** From step k on: the number of steps when the block is reached within {@code most}, else -1. */
    private int wind(int[] feet, int k, int most, int bx, int by, int bz, IntPredicate diggable, Skip skip) {
        int fx = feet[3 * k], fy = feet[3 * k + 1], fz = feet[3 * k + 2];
        if (tunnelStance(fx, fy, fz, bx, by, bz)) return k;
        int left = most - k, side = Math.max(0, Math.abs(bx - fx) - 1) + Math.max(0, Math.abs(bz - fz) - 1);
        if (left <= 0 || by > fy + 1 || Math.max(fy - by, side) > left) return -1;
        boolean down = fy > by;
        for (int[] d : orderedDirs(bx - fx, bz - fz)) {
            if (--windLeft < 0) return -1;
            int nx = fx + d[0], nz = fz + d[1], ny = down ? fy - 1 : fy;
            if (nx == bx && nz == bz && by >= ny - 1 && by <= fy + 1) continue;   // (not through the block, nor onto it)
            boolean bad = dug(feet, k, nx, ny - 1, nz);   // (its floor is gone)
            for (int i = 0; i <= k && !bad; i++) bad = feet[3 * i] == nx && feet[3 * i + 2] == nz && (feet[3 * i + 1] == ny || feet[3 * i + 1] - 1 >= ny && feet[3 * i + 1] - 1 <= fy + 1);   // (been there, or it digs that step's floor)
            if (bad) continue;
            int[] cells = down ? new int[] {nx, fy + 1, nz, nx, fy, nz, nx, fy - 1, nz} : new int[] {nx, fy + 1, nz, nx, fy, nz};
            if (!stepOk(cells, nx, ny, nz, diggable, skip)) continue;
            feet[3 * k + 3] = nx; feet[3 * k + 4] = ny; feet[3 * k + 5] = nz;
            int n = wind(feet, k + 1, most, bx, by, bz, diggable, skip);
            if (n >= 0) return n;
        }
        return -1;
    }

    private static long key(int x, int y, int z) { return ((long) x & 0x3FFFFFF) << 38 | ((long) z & 0x3FFFFFF) << 12 | ((long) y & 0xFFF); }

    /** The end of a staircase: beside the block with it at the feet or the head (its drop lands at the feet; one under the feet falls into a hole). */
    static boolean tunnelStance(int sx, int sy, int sz, int bx, int by, int bz) {
        int dx = Math.abs(sx - bx), dz = Math.abs(sz - bz), dy = sy - by;
        return dx <= 1 && dz <= 1 && dx + dz > 0 && (dy == 0 || dy == -1);
    }

    /** The cell is a stance for the block (the rule {@link #find} lists stances by). */
    static boolean stanceFor(int sx, int sy, int sz, int bx, int by, int bz) {
        int dx = Math.abs(sx - bx), dz = Math.abs(sz - bz), dy = sy - by;
        return dx <= 1 && dz <= 1 && (dx != 0 || dz != 0) && dy >= -2 && dy <= 1;
    }

    /** A free side (a walk-through cell beside it): the block below a trunk log has one, a stone under the ground surface has not (so a stone mass is not skipped). */
    private boolean openSide(int x, int y, int z) {
        return StateInfo.walkThrough[w.get(x + 1, y, z)] || StateInfo.walkThrough[w.get(x - 1, y, z)] || StateInfo.walkThrough[w.get(x, y, z + 1)] || StateInfo.walkThrough[w.get(x, y, z - 1)];
    }

    private static int[][] orderedDirs(int dx, int dz) {
        int sx = Integer.signum(dx), sz = Integer.signum(dz);
        java.util.List<int[]> l = new ArrayList<>();
        if (Math.abs(dx) >= Math.abs(dz)) { if (sx != 0) l.add(new int[] {sx, 0}); if (sz != 0) l.add(new int[] {0, sz}); }
        else { if (sz != 0) l.add(new int[] {0, sz}); if (sx != 0) l.add(new int[] {sx, 0}); }
        for (int[] d : new int[][] {{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
            boolean have = false;
            for (int[] e : l) if (e[0] == d[0] && e[1] == d[1]) have = true;
            if (!have) l.add(d);
        }
        return l.toArray(new int[0][]);
    }

    /** The cells of one step may be dug or are clear, none has liquid in or beside it, the floor of the step is solid, nothing heavy hangs over. */
    private boolean stepOk(int[] cells, int nx, int ny, int nz, IntPredicate diggable, Skip skip) {
        for (int k = 0; k < cells.length; k += 3) {
            int x = cells[k], y = cells[k + 1], z = cells[k + 2];
            int s = w.get(x, y, z);
            if (liquid(s) || liquidNear(x, y, z)) return false;
            if (!StateInfo.walkThrough[s]) {
                if (!diggable.test(s)) return false;
                if (skip != null && skip.skip(x, y, z)) return false;
            }
        }
        int hx = cells[0], hy = cells[1], hz = cells[2];
        if (StateInfo.gravity[w.get(hx, hy + 1, hz)]) return false;
        int floor = w.get(nx, ny - 1, nz);
        if (StateInfo.walkThrough[floor] || liquid(floor)) return false;
        // (the floor is not one of the cells this step digs)
        for (int k = 0; k < cells.length; k += 3) if (cells[k] == nx && cells[k + 1] == ny - 1 && cells[k + 2] == nz) return false;
        return true;
    }

    /** Liquid in the block's six neighbours: breaking it would let it run in (lava hurts, water makes the stance wet). */
    private boolean liquidNear(int x, int y, int z) {
        return liquid(w.get(x + 1, y, z)) || liquid(w.get(x - 1, y, z)) || liquid(w.get(x, y, z + 1)) || liquid(w.get(x, y, z - 1))
            || liquid(w.get(x, y + 1, z)) || liquid(w.get(x, y - 1, z));
    }

    /** Sand or gravel rests on it: broken, the pile drops into the cell beside the player's head (suffocation). Not for a falling block itself: a sand step takes piles. */
    private boolean holdsFalling(int x, int y, int z) { return StateInfo.gravity[w.get(x, y + 1, z)] && !StateInfo.gravity[w.get(x, y, z)]; }

    private static boolean liquid(int s) { return StateInfo.lava[s] || StateInfo.water[s] || StateInfo.fluid[s]; }

    /** Feet cell and head cell free of obstacles and liquid (the route search decides whether the cell can be stood in). */
    private boolean roomToStand(int x, int y, int z) {
        int f = w.get(x, y, z), h = w.get(x, y + 1, z);
        return StateInfo.walkThrough[f] && StateInfo.walkThrough[h] && !liquid(f) && !liquid(h) && !StateInfo.hazard[f] && !StateInfo.hazard[h] && !StateInfo.powder[f] && !StateInfo.powder[h];
    }
}
