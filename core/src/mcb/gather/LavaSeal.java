package mcb.gather;

/**
 * Lava touches the player and there is no way to walk from it (a pit with the lava in its exit):
 * which cell to put a block into, so that it flows in no more. The cells above come first, lava runs down.
 */
public final class LavaSeal {
    private LavaSeal() { }

    public interface World {
        boolean lava(int x, int y, int z);
        /** A block can be put there now: something to click on in sight and in reach, and the place may be built on. */
        boolean placeable(int x, int y, int z);
    }

    /** The cells that touch the two cells of the body, as offsets from the feet: over the head, round the head, round the feet. */
    private static final int[][] AROUND = {{0, 2, 0}, {1, 1, 0}, {-1, 1, 0}, {0, 1, 1}, {0, 1, -1}, {1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}};

    /** {x, y, z} of the cell to shut, or null: no lava touches the body, or none of it can be shut. */
    public static int[] next(World w, int x, int y, int z) {
        for (int[] o : AROUND)
            if (w.lava(x + o[0], y + o[1], z + o[2]) && w.placeable(x + o[0], y + o[1], z + o[2])) return new int[] {x + o[0], y + o[1], z + o[2]};
        return null;
    }
}
