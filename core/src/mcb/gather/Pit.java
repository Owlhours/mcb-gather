package mcb.gather;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Set;

/**
 * Whether the bot is shut in: from where it stands, on foot (a step or jump of one up, drops of up to three, swimming), it gets nowhere. In the strip
 * beside the base Baritone may not dig; a pit the bot dug there itself was a trap (seen). Standing still alone says too little: on open ground at the
 * foot of a cliff the walk finds another way later, and digging made it worse.
 */
public final class Pit {
    private Pit() {}

    public interface World {
        /** Nothing to collide with (air, water, grass). */
        boolean open(int x, int y, int z);
        boolean water(int x, int y, int z);
    }

    /** Farther than this sideways, or more cells than this: not shut in. */
    static final int FAR = 7, MANY = 80, DROP = 3;

    public static boolean shutIn(World w, int x, int y, int z) {
        Set<Cell> seen = new HashSet<>(); ArrayDeque<Cell> todo = new ArrayDeque<>();
        Cell s = new Cell(x, y, z); seen.add(s); todo.add(s);
        while (!todo.isEmpty()) {
            Cell c = todo.poll();
            if (Math.abs(c.x() - x) >= FAR || Math.abs(c.z() - z) >= FAR || seen.size() > MANY) return false;
            if (w.water(c.x(), c.y(), c.z())) add(w, seen, todo, c.x(), c.y() + 1, c.z());   // (up through water)
            for (int d = 0; d < 4; d++) {
                int nx = c.x() + (d == 0 ? 1 : d == 1 ? -1 : 0), nz = c.z() + (d == 2 ? 1 : d == 3 ? -1 : 0);
                if (w.open(c.x(), c.y() + 2, c.z())) add(w, seen, todo, nx, c.y() + 1, nz);
                if (!w.open(nx, c.y() + 1, nz)) continue;
                for (int k = 0; k <= DROP && w.open(nx, c.y() - k, nz); k++) if (stand(w, nx, c.y() - k, nz)) { add(w, seen, todo, nx, c.y() - k, nz); break; }
            }
        }
        return true;
    }

    private static void add(World w, Set<Cell> seen, ArrayDeque<Cell> todo, int x, int y, int z) {
        if (!w.open(x, y, z) || !w.open(x, y + 1, z) || !stand(w, x, y, z)) return;
        Cell c = new Cell(x, y, z);
        if (seen.add(c)) todo.add(c);
    }

    private static boolean stand(World w, int x, int y, int z) { return !w.open(x, y - 1, z) || w.water(x, y, z); }
}
