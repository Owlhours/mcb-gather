package mcb.gather;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Where the world seed allows a village: the game's own rule for spreading them (one try in every square of {@link #SPACING} chunks, the
 * outer {@link #SEPARATION} left free). Whether one stands there depends on the biome as well, which the caller asks for.
 */
public final class Villages {
    private Villages() { }

    /** The game's numbers (worldgen/structure_set/villages.json). */
    static final int SPACING = 34, SEPARATION = 8, SALT = 10387312;

    /** Its hay and fields stand within this many chunks of a village's first one (6 lands measured: 5 at most). */
    public static final int REACH = 6;

    /** The one chunk {x, z} of the square {@code sx sz} where a village may begin. */
    static int[] place(long seed, int sx, int sz) {
        Random r = new Random(sx * 341873128712L + sz * 132897987541L + seed + SALT);
        return new int[] {sx * SPACING + r.nextInt(SPACING - SEPARATION), sz * SPACING + r.nextInt(SPACING - SEPARATION)};
    }

    /** The chunks {x, z} within {@code radius} chunks of the chunk {@code cx cz} where a village may begin, nearest first. */
    public static List<int[]> near(long seed, int cx, int cz, int radius) {
        List<int[]> out = new ArrayList<>();
        for (int sx = Math.floorDiv(cx - radius, SPACING); sx <= Math.floorDiv(cx + radius, SPACING); sx++)
            for (int sz = Math.floorDiv(cz - radius, SPACING); sz <= Math.floorDiv(cz + radius, SPACING); sz++) {
                int[] c = place(seed, sx, sz);
                if (d2(c, cx, cz) <= (long) radius * radius) out.add(c);
            }
        out.sort(java.util.Comparator.comparingLong(c -> d2(c, cx, cz)));
        return out;
    }

    private static long d2(int[] c, int cx, int cz) { return (long) (c[0] - cx) * (c[0] - cx) + (long) (c[1] - cz) * (c[1] - cz); }
}
