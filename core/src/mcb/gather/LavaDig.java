package mcb.gather;

import java.util.HashMap;
import java.util.Map;
import java.util.PriorityQueue;

/**
 * Lava has reached the bot inside the base and fleeing left it standing: the quickest way out by its own keys. First one without
 * digging ({@code dig} false); only when there is none, one through blocks that may be dug (natural ground, never
 * anything built and no container). The caller says what may be dug and how long it takes.
 */
public final class LavaDig {
    private LavaDig() { }

    public interface World {
        /** {@link LavaWay#OPEN}, {@link LavaWay#LAVA}, {@link LavaWay#WATER} or {@link LavaWay#SOLID}. */
        int at(int x, int y, int z);
        /** Ticks to break the solid block; -1: it stays. */
        int dig(int x, int y, int z);
    }

    /** The next move: to the cell {@code x y z}; {@code shut}: the block to break first, or null. {@code there}: it stands safe already. */
    public record Step(int x, int y, int z, int[] shut, boolean there) { }

    static final int R = 5, FAR = 3;
    /** A cell on foot, and one through lava (0.04 blocks a tick); a block that lava lies behind; a step up into water or from beside lava (in lava it hardly gets up a block). */
    private static final int WALK = 5, WADE = 25, OPENS = 40, WET_STEP = 60;

    private record Cell(int x, int y, int z) { }
    private record Todo(int cost, Cell c) { }

    /**
     * Null: no way. It ends where no lava touches and {@link #FAR} cells from where the escape began ({@code from0}: x y z), or two up from there: a corner of the
     * same hole fills up next (seen), and measured from where it stands now it turned round and round (seen).
     */
    public static Step next(World w, int[] from0, int x, int y, int z, boolean dig) {
        Map<Cell, Integer> cost = new HashMap<>();
        Map<Cell, Cell> from = new HashMap<>();
        PriorityQueue<Todo> q = new PriorityQueue<>((a, b) -> Integer.compare(a.cost, b.cost));
        Cell s = new Cell(x, y, z);
        boolean wet = in(w, s);
        cost.put(s, 0);
        q.add(new Todo(0, s));
        while (!q.isEmpty()) {
            Todo t = q.poll();
            Cell c = t.c;
            if (t.cost > cost.get(c)) continue;
            boolean far = Math.max(Math.abs(c.x - from0[0]), Math.abs(c.z - from0[2])) >= FAR || c.y - from0[1] >= 2;
            if (far && !touched(w, c)) {
                if (c.equals(s)) return new Step(x, y, z, null, true);
                while (!from.get(c).equals(s)) c = from.get(c);
                return new Step(c.x, c.y, c.z, shut(w, s, c), false);
            }
            for (int d = 0; d < 4; d++) {
                int nx = c.x + (d == 0 ? 1 : d == 1 ? -1 : 0), nz = c.z + (d == 2 ? 1 : d == 3 ? -1 : 0);
                if (Math.abs(nx - x) > R || Math.abs(nz - z) > R) continue;
                // one up
                if (c.y - y < R && w.at(nx, c.y, nz) == LavaWay.SOLID) relax(w, cost, from, q, t, new Cell(nx, c.y + 1, nz), dig, wet);
                // level, or down where it is open
                int ny = c.y;
                if (w.at(nx, ny, nz) != LavaWay.SOLID && w.at(nx, ny + 1, nz) != LavaWay.SOLID) while (ny > c.y - 3 && w.at(nx, ny, nz) == LavaWay.OPEN && w.at(nx, ny - 1, nz) != LavaWay.SOLID) ny--;
                if (w.at(nx, ny - 1, nz) == LavaWay.SOLID || w.at(nx, ny, nz) == LavaWay.WATER) relax(w, cost, from, q, t, new Cell(nx, ny, nz), dig, wet);
            }
        }
        return null;
    }

    private static boolean in(World w, Cell c) { return w.at(c.x, c.y, c.z) == LavaWay.LAVA || w.at(c.x, c.y + 1, c.z) == LavaWay.LAVA; }

    private static void relax(World w, Map<Cell, Integer> cost, Map<Cell, Cell> from, PriorityQueue<Todo> q, Todo t, Cell n, boolean dig, boolean wet) {
        boolean lava = in(w, n), up = n.y > t.c.y;
        if (lava && !wet) return;   // (it stands dry: not through lava)
        // (out of lava nobody climbs onto a block with water or lava over it: the game lifts a swimmer over an edge only into a free place)
        if (up && in(w, t.c) && w.at(n.x, n.y, n.z) != LavaWay.OPEN && w.at(n.x, n.y, n.z) != LavaWay.SOLID) return;
        int c = t.cost + (lava ? WADE : WALK) + (up && (w.at(n.x, n.y, n.z) == LavaWay.WATER || touched(w, t.c)) ? WET_STEP : 0);
        for (int[] b : through(t.c, n)) {
            if (w.at(b[0], b[1], b[2]) != LavaWay.SOLID) continue;
            int k = dig ? w.dig(b[0], b[1], b[2]) : -1;
            if (k < 0) return;
            c += k;
            for (int[] o : SIDES) {
                int ox = b[0] + o[0], oy = b[1] + o[1], oz = b[2] + o[2];
                boolean own = ox == t.c.x && oz == t.c.z;
                if (!own && w.at(ox, oy, oz) == LavaWay.LAVA) { c += OPENS; break; }
            }
        }
        Integer old = cost.get(n);
        if (old != null && old <= c) return;
        cost.put(n, c);
        from.put(n, t.c);
        q.add(new Todo(c, n));
    }

    private static final int[][] SIDES = {{0, 1, 0}, {1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}};

    /** The cells the body goes through, in the order they are opened. */
    private static int[][] through(Cell a, Cell n) {
        if (n.y > a.y) return new int[][] {{a.x, a.y + 2, a.z}, {n.x, n.y + 1, n.z}, {n.x, n.y, n.z}};
        return new int[][] {{n.x, a.y + 1, n.z}, {n.x, a.y, n.z}};
    }

    private static int[] shut(World w, Cell a, Cell n) {
        for (int[] b : through(a, n)) if (w.at(b[0], b[1], b[2]) == LavaWay.SOLID) return b;
        return null;
    }

    /** Lava in the body's two cells, beside them or over them. */
    private static boolean touched(World w, Cell c) {
        for (int h = 0; h < 2; h++) {
            if (w.at(c.x, c.y + h, c.z) == LavaWay.LAVA) return true;
            for (int[] o : SIDES) if (w.at(c.x + o[0], c.y + h + o[1], c.z + o[2]) == LavaWay.LAVA) return true;
        }
        return false;
    }
}
