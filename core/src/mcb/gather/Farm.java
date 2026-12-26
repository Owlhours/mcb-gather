package mcb.gather;

import java.util.regex.Pattern;

/**
 * A farm the player named ({@code /mcbc farm add}): a kind and a box of cells, corners inclusive. The box and what holds it up
 * ({@link #kept}) are protected like the base (nothing is broken or placed there by a gathering run or a walker); the one exception is
 * its own harvest ({@link CaneHarvest}), in the box. The kinds so far: {@value #CANE}, and {@value #SHEEP} (a pen: its sheep are shorn, no block of it is broken),
 * and {@value #CHEST} (an automatic farm: its chests, barrels and shulker boxes are emptied).
 */
public record Farm(String name, String kind, int x0, int y0, int z0, int x1, int y1, int z1) {
    public static final String CANE = "cane", SHEEP = "sheep", CHEST = "chest", TREES = "trees", COBBLE = "cobble";
    /** The largest box: the harvest looks at every cell of it each tick, and all of it has to be loaded at once. */
    public static final int MAX_SIDE = 64, MAX_HEIGHT = 16;
    /**
     * How far round the box is kept too. A box drawn round the canes alone leaves outside it the sand they stand on, the floor
     * under the sand (sand falls), the water beside it and that water's walls and floor.
     */
    public static final int KEEP_SIDE = 2, KEEP_BELOW = 3, KEEP_ABOVE = 1;
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_.+-]{1,32}");

    /** The farm in the box between two corners, whichever way round they are given. */
    public static Farm of(String name, String kind, Cell a, Cell b) {
        return new Farm(name, kind, Math.min(a.x(), b.x()), Math.min(a.y(), b.y()), Math.min(a.z(), b.z()),
            Math.max(a.x(), b.x()), Math.max(a.y(), b.y()), Math.max(a.z(), b.z()));
    }

    /** Why this is no farm to keep, or null. */
    public String problem() {
        if (name == null || !NAME.matcher(name).matches()) return "a farm's name is 1 to 32 letters, digits, _ . + -";
        if (!CANE.equals(kind) && !SHEEP.equals(kind) && !CHEST.equals(kind) && !TREES.equals(kind) && !COBBLE.equals(kind))
            return "the kinds of farm so far are " + CANE + ", " + SHEEP + ", " + CHEST + ", " + TREES + " and " + COBBLE;
        if ((long) x1 - x0 >= MAX_SIDE || (long) z1 - z0 >= MAX_SIDE || (long) y1 - y0 >= MAX_HEIGHT)
            return "the box is too big (at most " + MAX_SIDE + " x " + MAX_HEIGHT + " high x " + MAX_SIDE + ")";
        return null;
    }

    public boolean contains(int x, int y, int z) {
        return x >= x0 && x <= x1 && y >= y0 && y <= y1 && z >= z0 && z <= z1;
    }

    /** Within {@code pad} of the box (0: in it). */
    public boolean near(int x, int y, int z, int pad) {
        return x >= x0 - pad && x <= x1 + pad && y >= y0 - pad && y <= y1 + pad && z >= z0 - pad && z <= z1 + pad;
    }

    /** The volume a run leaves alone: the box, {@value #KEEP_SIDE} sideways, {@value #KEEP_BELOW} below and {@value #KEEP_ABOVE} above. */
    public Farm kept() {
        return new Farm(name, kind, x0 - KEEP_SIDE, y0 - KEEP_BELOW, z0 - KEEP_SIDE, x1 + KEEP_SIDE, y1 + KEEP_ABOVE, z1 + KEEP_SIDE);
    }

    /** The box shares a cell with the box of {@code sx} x {@code sy} x {@code sz} cells whose lowest corner is (x, y, z). */
    public boolean overlaps(int x, int y, int z, int sx, int sy, int sz) {
        return x <= x1 && x + sx > x0 && y <= y1 && y + sy > y0 && z <= z1 && z + sz > z0;
    }

    /** The first of the farms whose box holds the cell, or null. */
    public static Farm at(Iterable<Farm> farms, int x, int y, int z) {
        for (Farm f : farms) if (f.contains(x, y, z)) return f;
        return null;
    }

    /** For the settings file (the name is its key). */
    public String encode() {
        return kind + " " + x0 + " " + y0 + " " + z0 + " " + x1 + " " + y1 + " " + z1;
    }

    /** {@link #encode} read back; null when it is no farm. */
    public static Farm decode(String name, String text) {
        String[] w = text.trim().split("\\s+");
        if (w.length != 7) return null;
        try {
            Farm f = of(name, w[0], new Cell(Integer.parseInt(w[1]), Integer.parseInt(w[2]), Integer.parseInt(w[3])),
                new Cell(Integer.parseInt(w[4]), Integer.parseInt(w[5]), Integer.parseInt(w[6])));
            return f.problem() == null ? f : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public String boxText() {
        return x0 + " " + y0 + " " + z0 + " to " + x1 + " " + y1 + " " + z1;
    }
}
