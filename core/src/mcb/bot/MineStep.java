package mcb.bot;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * What the own miner remembers (no Minecraft in here, so it can be tested): for a run the floors of its stairs and the way back up, for a kind of block
 * whether Baritone has it and whether it moved, for a step the height it started at and the staircases given up, for a staircase how far it is.
 */
public final class MineStep {
    private static final int NONE = Integer.MAX_VALUE;
    /** How far below the start of the step stone and ore are dug for, and any other or far-off exposed block is taken. */
    public static final int DEEP = 8, FAR = 3;

    // the run
    private final Set<Long> floors = new HashSet<>();
    /** Where the stairs come up (x,y,z), null if there are none; and whether a shaft was dug since (no way to walk back up). */
    public int[] anchor;
    public boolean shaftSinceAnchor;
    // the kind of block
    /** The step went to Baritone: it keeps it until a step for another kind starts. */
    public boolean handed;
    /** It went to a better place for its stairs once already. */
    public boolean moved;
    // the step
    public int startY = NONE;
    /** Staircases given up or not found in a row. */
    public int fails;
    private boolean dugDown;
    /** The cells it opened in this step: blocks it broke, and the steps of its stairs. */
    private final Set<Long> opened = new HashSet<>();
    // the staircase
    public MinePlan.Tunnel path;
    /** Steps made; cells of the next one done; ticks spent on the present cell or walk. */
    public int step, dug, ticks;
    public boolean walking;
    private List<int[]> pathFloors = List.of();

    /** A new gather run starts from nothing. */
    public void newRun() { floors.clear(); anchor = null; shaftSinceAnchor = false; newKind(); }
    /** A step for another kind of block than the last. */
    public void newKind() { handed = false; moved = false; }
    /** A step starts (or is started again) with the player at height y. */
    public void begin(int y) { startY = y; dugDown = false; fails = 0; opened.clear(); }
    /** Back up its stairs before it looks for a block: the limits count from there. */
    public void backUp(int y) { startY = y; anchor = null; }
    /** Arrived at the better place. The limits count from the ground there, not from the tree it came from; but not again once it dug down (it chained down 27 blocks once). */
    public void movedTo(int y) { moved = true; if (!dugDown) startY = y; fails = 0; }

    /** Baritone takes the step. It digs on from here, so the miner's stairs are no way back up any more. */
    public void toBaritone() { handed = true; fails = 0; anchor = null; }
    /** It broke this block. */
    public void broke(int x, int y, int z) { opened.add(key(x, y, z)); }
    /** A cell it opened in this step: part of its own hole. */
    public boolean isOwn(int x, int y, int z) { return opened.contains(key(x, y, z)); }

    /** The lowest block of the step's kind it may take. */
    public int lowest(boolean deep) { return startY == NONE ? Integer.MIN_VALUE : startY - (deep ? DEEP : FAR); }
    /** The same for exposed blocks away from the player: it does not walk down a hill for one. */
    public int lowestFar() { return lowest(false); }
    /** The lowest block a staircase from a better place may go to: that place's own limit, unless it dug down already. */
    public int lowestAfterMove() { return dugDown ? lowest(true) : Integer.MIN_VALUE; }

    /** Down in its own stairs, with a walk back up them: more than 2 below where they come up, within 40. */
    public boolean belowStairs(int x, int y, int z) {
        if (anchor == null || shaftSinceAnchor || y >= anchor[1] - 2) return false;
        long dx = x - anchor[0], dy = y - anchor[1], dz = z - anchor[2];
        return dx * dx + dy * dy + dz * dz < 40 * 40;
    }

    /** Starts a staircase from the player's cell. Everything counted for the last one starts again: a slow walk there must not use up this one's time for a cell. */
    public void stairs(MinePlan.Tunnel t, int x, int y, int z) {
        path = t; step = 0; dug = 0; ticks = 0; walking = false; dugDown = true;
        if (anchor == null || y > anchor[1]) { anchor = new int[] {x, y, z}; shaftSinceAnchor = false; }
        pathFloors = t.floors();
        if (t.steps > 0 && pathFloors.isEmpty()) shaftSinceAnchor = true;
        keepFloor(0);
    }

    /** The player is in the next step. */
    public void stepDone() {
        step++; dug = 0; ticks = 0; keepFloor(step);
        if (path != null && 3 * step + 2 < path.feet.length) broke(path.feet[3 * step], path.feet[3 * step + 1], path.feet[3 * step + 2]);
    }

    /** (each when its step is reached: a staircase given up leaves no undug block forbidden) */
    private void keepFloor(int k) { if (k < pathFloors.size()) { int[] c = pathFloors.get(k); floors.add(key(c[0], c[1], c[2])); } }
    /** A floor of stairs dug in this run: left alone, they are the way back up. */
    public boolean isFloor(int x, int y, int z) { return floors.contains(key(x, y, z)); }

    private static long key(int x, int y, int z) { return ((long) x & 0x3FFFFFF) << 38 | ((long) z & 0x3FFFFFF) << 12 | ((long) y & 0xFFF); }
}
