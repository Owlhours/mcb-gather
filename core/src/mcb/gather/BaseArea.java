package mcb.gather;

/**
 * The player's base: the area round the containers the run read (and where it started), plus a margin, within a height
 * range round those containers. Nothing there is broken by the run.
 */
public final class BaseArea {
    private BaseArea() { }

    /** A container the survey found. {@code depot}: the run's own chest at the build site. {@code read}: opened, or at least stood at. */
    public record Container(Cell pos, boolean depot, boolean read) { }

    /** Inclusive sideways bounds; {@code yLo}/{@code yHi} mean something only when {@code hasBase}. */
    public record Region(boolean hasBase, int x0, int z0, int x1, int z1, int yLo, int yHi) { }

    public static Region of(Cell center, int radius, int margin, Iterable<Container> boxes) {
        int ax = center.x(), bx = center.x(), az = center.z(), bz = center.z();
        int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;   // (the containers' heights only: the survey's centre is where the bot stood)
        boolean any = false;
        for (Container b : boxes) {
            if (b.depot() || distSqr(b.pos(), center) > (double) radius * radius) continue;   // (a supply container elsewhere is not the base)
            // (a chest the bot could not get to, buried or behind rock, is not a base it works from: some runs
            // never left their "base"; a container the survey skipped is never read)
            if (!b.read()) continue;
            any = true;
            ax = Math.min(ax, b.pos().x()); bx = Math.max(bx, b.pos().x());
            az = Math.min(az, b.pos().z()); bz = Math.max(bz, b.pos().z());
            lo = Math.min(lo, b.pos().y()); hi = Math.max(hi, b.pos().y());
        }
        return new Region(any, ax - margin, az - margin, bx + margin, bz + margin, any ? lo - 24 : 0, any ? hi + 16 : 0);
    }

    /** A block at height y is within the base's height range. */
    public static boolean blockInHeights(int y, int yLo, int yHi) {
        return y >= yLo && y <= yHi;
    }

    /** A player with feet at y is within the base's height range (up in a treetop it is not in the base). */
    public static boolean playerInHeights(double y, int yLo, int yHi) {
        return y >= yLo && y <= yHi + 1;
    }

    private static double distSqr(Cell a, Cell b) {
        double x = a.x() - b.x(), y = a.y() - b.y(), z = a.z() - b.z();
        return x * x + y * y + z * z;
    }
}
