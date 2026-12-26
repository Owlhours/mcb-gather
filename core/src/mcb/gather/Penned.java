package mcb.gather;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Set;

/**
 * Whether an animal is shut in: somebody's, and left alone (never a fenced animal). A flood fill over the
 * cells it could walk to from where it stands (one step up, a drop of up to 3; never over a fence, wall or gate, which
 * stand 1.5 high). It is penned when that ends within {@link #REACH} of it and {@link #MAX_CELLS} cells, whatever holds
 * it: fence, wall, glass or rock (a wild sheep in a pit or on an islet is left too). A fence line it can walk round is
 * no pen. Detected: every enclosure up to 129 x 129 inside; a wider one counts as open land.
 */
public final class Penned {
    private Penned() { }

    /** How far sideways, or over how many cells, an animal must be able to get to count as free. */
    public static final int REACH = 128, MAX_CELLS = 20_000;

    /** What the check asks of the world. */
    public interface World {
        /** Has a collision box and is not a barrier: stood on, or in the way of the body. */
        boolean solid(int x, int y, int z);
        /** A fence, wall or fence gate. */
        boolean barrier(int x, int y, int z);
    }

    private static final int[][] SIDES = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    public static boolean penned(World w, Cell at) {
        Set<Cell> seen = new HashSet<>();
        ArrayDeque<Cell> open = new ArrayDeque<>();
        seen.add(at);
        open.add(at);
        while (!open.isEmpty()) {
            Cell c = open.remove();
            for (int[] d : SIDES) {
                int x = c.x() + d[0], y = c.y(), z = c.z() + d[1];
                if (w.barrier(x, y, z) || w.barrier(x, y - 1, z)) continue;
                if (w.solid(x, y, z)) {
                    // a step up: its own head room, room for the body on top
                    if (w.barrier(x, y + 1, z)) continue;   // (a fence on a step)
                    if (w.solid(x, y + 1, z) || w.solid(x, y + 2, z) || w.solid(c.x(), y + 2, c.z())) continue;
                    y++;
                } else {
                    if (w.solid(x, y + 1, z)) continue;
                    int fall = 0;
                    while (fall <= 3 && !w.solid(x, y - 1, z) && !w.barrier(x, y - 1, z)) { y--; fall++; }
                    if (fall > 3) continue;
                    if (w.barrier(x, y - 1, z)) continue;
                }
                Cell n = new Cell(x, y, z);
                if (!seen.add(n)) continue;
                if (Math.abs(x - at.x()) > REACH || Math.abs(z - at.z()) > REACH || seen.size() > MAX_CELLS) return false;
                open.add(n);
            }
        }
        return true;
    }
}
