package mcb.gather;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * Which cells a sugar cane harvest breaks. A cane may be broken only when the block below it is cane: the bottom block of a plant
 * stays and grows again. Of each column the lowest such cell is broken; what stands on it falls by itself.
 */
public final class CaneHarvest {
    private CaneHarvest() { }

    /** What the harvest asks of the world: is there sugar cane in the cell? */
    public interface World {
        boolean cane(int x, int y, int z);
    }

    /** The harvest of this farm may break the cell: a cane in its box, standing on a cane (which may lie below the box). */
    public static boolean mayBreak(Farm farm, World w, int x, int y, int z) {
        return farm.contains(x, y, z) && w.cane(x, y, z) && w.cane(x, y - 1, z);
    }

    /** The cells to break now: per column of the box the lowest that {@link #mayBreak}, in x then z order. */
    public static List<Cell> breaks(Farm farm, World w) {
        List<Cell> out = new ArrayList<>();
        for (int x = farm.x0(); x <= farm.x1(); x++) for (int z = farm.z0(); z <= farm.z1(); z++)
            for (int y = farm.y0(); y <= farm.y1(); y++)
                if (mayBreak(farm, w, x, y, z)) { out.add(new Cell(x, y, z)); break; }
        return out;
    }

    /** The cell whose middle is nearest to (x, y, z), the first of equals; null when there is none. */
    public static Cell nearest(Collection<Cell> cells, double x, double y, double z) {
        Cell best = null;
        double bd = Double.MAX_VALUE;
        for (Cell c : cells) {
            double dx = c.x() + 0.5 - x, dy = c.y() + 0.5 - y, dz = c.z() + 0.5 - z, d = dx * dx + dy * dy + dz * dz;
            if (d < bd) { bd = d; best = c; }
        }
        return best;
    }
}
