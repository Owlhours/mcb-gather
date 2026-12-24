package mcb.gather;

/**
 * The player's containers a gathering run could not reach (a sealed room, an iron door): what is built round each of
 * them is not broken, nothing is put down there, and nothing is gathered from there. A guard only, not a base: the run
 * does not walk out of it before gathering, and natural ground in it may still be dug as a way out (the caller's rule),
 * so it cannot hold the bot.
 *
 * <p>Which containers: one with something built near it ({@link #SIDE_LOOK}). A chest with only natural ground round it
 * (buried treasure, a bare chest) gets no zone: natural chests need no protection. A structure's chest
 * (dungeon, village, mineshaft, shipwreck) has built blocks by it and is guarded like a player's, which costs nothing but
 * what stands within the zone: unsure errs towards guarding. A player's chest with no built block that near (a
 * dirt-floored hall with far walls and no roof, a room of bare stone with its door far off) is taken for natural: only
 * the chest itself is kept then.</p>
 *
 * <p>The zone's size: 8 sideways covers a room of up to 17 across round its chest, 4 below its floor and foundation,
 * 6 above its ceiling and roof. A bigger house is only partly covered.</p>
 */
public final class ChestGuard {
    public static final int SIDE = 8, BELOW = 4, ABOVE = 6;
    /** How far round a container built blocks are looked for. */
    public static final int SIDE_LOOK = 5, BELOW_LOOK = 2, ABOVE_LOOK = 4;
    public static final ChestGuard NONE = new ChestGuard(new int[0][], new int[0][]);

    /** What the classification asks of the world. */
    public interface Around {
        /** Something a world is not generated with in open nature: built. Air, fluids, ground, ores and plants are not. */
        boolean built(int x, int y, int z);
    }

    /** Whether the container at (x,y,z) (its second half at (ox,oy,oz), the same cell if single) gets a zone. */
    public static boolean looksBuilt(Around a, int x, int y, int z, int ox, int oy, int oz) {
        for (int dx = -SIDE_LOOK; dx <= SIDE_LOOK; dx++) for (int dy = -BELOW_LOOK; dy <= ABOVE_LOOK; dy++) for (int dz = -SIDE_LOOK; dz <= SIDE_LOOK; dz++) {
            int qx = x + dx, qy = y + dy, qz = z + dz;
            if (qx == x && qy == y && qz == z || qx == ox && qy == oy && qz == oz) continue;
            if (a.built(qx, qy, qz)) return true;
        }
        return false;
    }

    private final int[][] zones, cells;

    /** {@code zones}: one {x, y, z} for each container with a zone; {@code cells}: every container's own cells. */
    public ChestGuard(int[][] zones, int[][] cells) { this.zones = zones.clone(); this.cells = cells.clone(); }

    public boolean isEmpty() { return zones.length == 0 && cells.length == 0; }

    public int zoneCount() { return zones.length; }

    /** Whether the cell is in a zone. */
    public boolean covers(int x, int y, int z) { return meets(x, y, z, x, y, z); }

    /** Whether the cell is an unreached container itself (never broken, built round it or not). */
    public boolean holds(int x, int y, int z) {
        for (int[] c : cells) if (c[0] == x && c[1] == y && c[2] == z) return true;
        return false;
    }

    /** Whether any cell of the box x0..x1, y0..y1, z0..z1 (inclusive) is in a zone. */
    public boolean meets(int x0, int y0, int z0, int x1, int y1, int z1) {
        for (int[] c : zones)
            if (x1 >= c[0] - SIDE && x0 <= c[0] + SIDE && z1 >= c[2] - SIDE && z0 <= c[2] + SIDE && y1 >= c[1] - BELOW && y0 <= c[1] + ABOVE) return true;
        return false;
    }

    /** The column nearest to (x, z) that has no zone within {@code margin} blocks at any height, as {x, z}; null: none within 48. For a bot that
     *  finds no room for a crafting table because all it can reach lies in a zone (chests in reach of the site). */
    public int[] clearColumn(int x, int z, int margin) {
        int[] best = null;
        long bd = Long.MAX_VALUE;
        for (int dx = -48; dx <= 48; dx++) for (int dz = -48; dz <= 48; dz++) {
            long d = (long) dx * dx + (long) dz * dz;
            if (d >= bd || meets(x + dx - margin, -4096, z + dz - margin, x + dx + margin, 4096, z + dz + margin)) continue;
            bd = d; best = new int[] {x + dx, z + dz};
        }
        return best;
    }

    /** The containers with zones, for going over their cells. */
    public int[][] zones() { return zones.clone(); }
}
