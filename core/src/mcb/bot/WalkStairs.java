package mcb.bot;

import mcb.build.StateInfo;

/**
 * (own walker) Stairs dug up through rock, as {@link Nav.ExtraSteps} of the route search; {@link WalkPlan} sets it for its searches that may dig.
 * From the ground at (x,y,z) onto the step (nx,y,nz), a solid full block, one up: the two cells above the step and the bot's own head cell are
 * broken as far as they are solid (the mine rule says which may be; -1 refuses the move). Kind MINE: the follower breaks the cells (the target's
 * feet cell and head cell, then the own head cell) and jumps. One of these belongs to one Nav (its notes are per cell of that search).
 */
final class WalkStairs implements Nav.ExtraSteps {
    /** Per node the nearest MINE step on its route, itself included (-1: none). */
    private int[] lastMine;

    @Override public void start(Nav nav, int start) { if (lastMine == null) lastMine = new int[nav.grid().cur.length]; lastMine[start] = -1; }

    @Override public boolean allows(Nav nav, int from, int i, int x, int y, int z, byte h) {
        if (h != Nav.SWIM && h != Nav.LADDER && floorDug(nav, from, x, y - 1, z)) return false;
        lastMine[i] = h == Nav.MINE ? i : lastMine[from];
        return true;
    }

    /** That a dug cell is open above holds for a shaft down, not for a cell dug into sideways or a step up: there the rock over the head is still there. */
    @Override public boolean headShut(Nav nav, int i, int y) {
        if (nav.stepKind(i) != Nav.MINE) return false;
        int p = nav.cameFrom(i);
        return p >= 0 && nav.grid().yOf(p) <= y;
    }

    /** A stair up; afloat (a bank two or more up): a step cut into it from the water. */
    @Override public boolean side(Nav nav, int i, int x, int y, int z, int nx, int nz, int c, boolean afloat) { return mineStairUp(nav, i, x, y, z, nx, nz, c, afloat ? WET_BREAK : 1); }

    /** Whether the route to node {@code from} has itself broken cell (x,y,z): then it is no floor any more. The grid still shows
     *  it solid; without this a stair turned back on itself, onto the cell the bot's own head had been in. (A node's route may still change after it was
     *  asked: {@link WalkPlan} checks the finished route again.) */
    private boolean floorDug(Nav nav, int from, int x, int y, int z) {
        Grid g = nav.grid();
        int n = lastMine[from];
        for (int k = 0; n >= 0 && k < 256; k++) {
            int p = nav.cameFrom(n);
            if (p < 0) return false;
            if (breaks(g.xOf(p), g.yOf(p), g.zOf(p), g.xOf(n), g.yOf(n), g.zOf(n), x, y, z)) return true;
            n = lastMine[p];
        }
        return false;
    }

    /** Whether the MINE step from (px,py,pz) to (nx,ny,nz) leaves cell (x,y,z) empty: down, the column between; else the new feet and head cells and, one up, the cell over the old head. */
    static boolean breaks(int px, int py, int pz, int nx, int ny, int nz, int x, int y, int z) {
        if (px == nx && pz == nz) return x == nx && z == nz && y >= ny && y < py;
        return x == nx && z == nz && (y == ny || y == ny + 1) || ny > py && x == px && z == pz && y == py + 2;
    }

    /** Breaking while afloat takes 5 times as long; a block that would take longer than WET_MAX ticks then is not started. */
    private static final int WET_BREAK = 5, WET_MAX = 380;
    private boolean mineStairUp(Nav nav, int from, int x, int y, int z, int nx, int nz, int c, int slow) {
        Grid g = nav.grid();
        if (!g.in(nx, y + 2, nz) || !g.in(x, y + 2, z)) return false;
        int step = g.get(nx, y, nz);
        if (StateInfo.colTop[step] != 16 || StateInfo.anyTop[step] != 16 || nav.isScaffoldCell(g.idx(nx, y, nz))) return false;   // a full block to stand on
        int cost = 0;
        for (int k = 0; k < 3; k++) {
            int cx = k < 2 ? nx : x, cy = k == 0 ? y + 1 : y + 2, cz = k < 2 ? nz : z;
            if (g.passable(cx, cy, cz)) continue;
            int t = nav.mineTicksAt(cx, cy, cz);
            if (t < 0 || slow > 1 && t * slow > WET_MAX) return false;
            cost += t * slow + nav.mineCost;
        }
        if (cost == 0) return false;   // nothing to dig: the plain jump is offered
        nav.offer(from, nx, y + 1, nz, c + Nav.C_WALK + Nav.C_JUMP + cost, Nav.MINE);
        return true;
    }
}
