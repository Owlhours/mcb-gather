package mcb.gather;

import java.util.List;
import java.util.function.Predicate;

/** The cell beside the build box the bot walks back to, to start the build from. The box is at origin o, sx by sz. */
public final class WalkBack {
    private WalkBack() { }

    /**
     * The choice made before the run: the home itself if one can stand there and no water is near, else the nearest
     * cell within 3 of the box's sides, at the box floor's height or 1 off, where one can (a full top below that is not
     * mud, room for feet and head, no fluid) with no water near; if there is none, the home if one can stand there,
     * else the nearest cell to stand on, else the home. With no open site the box may go far from the player
     * ({@link BoxSite}), and a cell at the floor's height was then in the air over a mangrove swamp's mud (seen:
     * Baritone found no path to it and the walk back failed).
     */
    public static Cell cell(Ground g, Cell home, Cell o, int sx, int sz) {
        // (seen in 9 runs: "paused: in water" right at the build start,
        // the walk back ending in a pond by the box - GoHome stops within 2.5 of the cell - and the builder pausing in
        // water) a cell with no water within 2 first, then any one can stand on
        boolean ok = canStand(g, home);
        if (ok && !nearWater(g, home)) return home;
        Cell best = null, dry = null;
        double bd = Double.MAX_VALUE, dd = Double.MAX_VALUE;
        for (int x = o.x() - 3; x <= o.x() + sx + 2; x++) for (int z = o.z() - 3; z <= o.z() + sz + 2; z++) {
            if (x >= o.x() && x < o.x() + sx && z >= o.z() && z < o.z() + sz) continue;
            for (int dy : new int[] {0, -1, 1}) {
                Cell q = new Cell(x, o.y() + dy, z);
                double d = distSqr(q, home) + dy * dy;
                if ((d < bd || d < dd) && canStand(g, q)) {
                    if (d < bd) { best = q; bd = d; }
                    if (d < dd && !nearWater(g, q)) { dry = q; dd = d; }
                }
            }
        }
        if (dry != null) return dry;
        if (ok) return home;
        return best != null ? best : home;
    }

    /** Water or lava within 2 sideways of p, at its feet or the ground under it. */
    static boolean nearWater(Ground g, Cell p) {
        for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) for (int y = -1; y <= 0; y++)
            if (g.fluid(p.x() + x, p.y() + y, p.z() + z)) return true;
        return false;
    }

    public static boolean canStand(Ground g, Cell p) {
        if (!g.loaded(p.x(), p.y(), p.z())) return true;   // (not loaded: no reason to move it)
        if (!g.fullTop(p.x(), p.y() - 1, p.z()) || g.mud(p.x(), p.y() - 1, p.z()) || g.magma(p.x(), p.y() - 1, p.z())) return false;   // (mud: see BoxSite)
        for (int y = p.y(); y <= p.y() + 1; y++)
            if (g.collides(p.x(), y, p.z()) || g.fluid(p.x(), y, p.z())) return false;
        return true;
    }

    /**
     * The choice made again on the way back, from the world as it is then: a cell beside the box with its feet on the
     * box floor's level (else one up), with room and a floor ({@link #roomAndFloor}), nearest to {@code old}. As in
     * {@link #cell}, one off mud with no water near goes first, within 2 of the box's sides and then 3 out; if there is
     * none, one off mud within 2 and then 3 out; if there is none either, the nearest within 2 whatever it is. Null
     * only when there is no cell with room and a floor within 2.
     */
    public static Cell besideBox(Ground g, Cell old, Cell o, int sx, int sz, Predicate<Cell> skip) {
        Predicate<Cell> room = f -> !skip.test(f) && roomAndFloor(g, f);
        Cell any = nearest(old, o, sx, sz, 2, room);
        if (any == null) return null;   // (the caller then pillars or digs a cell, or keeps the old home)
        Predicate<Cell> offMud = room.and(f -> !g.mud(f.x(), f.y() - 1, f.z()) && !g.magma(f.x(), f.y() - 1, f.z()));
        for (Predicate<Cell> wanted : List.of(offMud.and(f -> !nearWater(g, f) && !nearWater(g, new Cell(f.x(), o.y(), f.z()))), offMud)) {
            for (int out = 2; out <= 3; out++) {
                Cell c = nearest(old, o, sx, sz, out, wanted);
                if (c != null) return c;
            }
        }
        return any;
    }

    /** The cell within {@code out} of the box's sides nearest to old that will do: at the floor's level, else one up. */
    private static Cell nearest(Cell old, Cell o, int sx, int sz, int out, Predicate<Cell> will) {
        Cell best = null; double bestD = Double.MAX_VALUE;
        for (int dy = 0; dy <= 1; dy++) {
            for (int x = o.x() - out; x < o.x() + sx + out; x++) for (int z = o.z() - out; z < o.z() + sz + out; z++) {
                if (x >= o.x() && x < o.x() + sx && z >= o.z() && z < o.z() + sz) continue;
                Cell f = new Cell(x, o.y() + dy, z);
                if (!will.test(f)) continue;
                double d = distSqr(f, old);
                if (d < bestD) { bestD = d; best = f; }
            }
            if (best != null) return best;
        }
        return null;
    }

    /** Feet and head cells without a collision box or fluid, and a full top under the feet. */
    public static boolean roomAndFloor(Ground g, Cell f) {
        for (int y = f.y(); y <= f.y() + 1; y++)
            if (g.collides(f.x(), y, f.z()) || g.fluid(f.x(), y, f.z())) return false;
        return g.fullTop(f.x(), f.y() - 1, f.z());
    }

    private static double distSqr(Cell a, Cell b) {
        double x = a.x() - b.x(), y = a.y() - b.y(), z = a.z() - b.z();
        return x * x + y * y + z * z;
    }
}
