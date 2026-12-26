package mcb.gather;

import java.util.Arrays;

/**
 * Out from under a ceiling in water when no open way leads to air: the cheapest way at head height, from cell to cell beside it, to a column that is open
 * from the head up to air; cells in the way may be dug. A bot that mines sand over water falls in and drifts under the rock beside the hole; the
 * hole's own lower cell is filled by the sand that fell with it (seen: held jump against the rock until it drowned).
 */
public final class WaterExit {
    private WaterExit() {}

    public interface World {
        /** Nothing to collide with. */
        boolean open(int x, int y, int z);
        /** Open and no liquid: there is air to breathe. */
        boolean air(int x, int y, int z);
        /** Ticks to dig a closed cell, or -1: not to be dug. */
        int dig(int x, int y, int z);
    }

    static final int R = 4, UP = 12, STEP = 6;

    /** The next cell (x, z) to go to from the head cell (hx,hy,hz), or null: no way out within reach. */
    public static int[] next(World w, int hx, int hy, int hz) {
        int n = 2 * R + 1, start = R * n + R;
        int[] cost = new int[n * n], from = new int[n * n];
        boolean[] done = new boolean[n * n];
        Arrays.fill(cost, Integer.MAX_VALUE);
        cost[start] = 0; from[start] = -1;
        while (true) {
            int c = -1;
            for (int i = 0; i < cost.length; i++) if (!done[i] && cost[i] < Integer.MAX_VALUE && (c < 0 || cost[i] < cost[c])) c = i;
            if (c < 0) return null;
            done[c] = true;
            int x = hx - R + c / n, z = hz - R + c % n;
            if (c != start && toAir(w, x, hy, z)) {
                while (from[c] != start) c = from[c];
                return new int[] {hx - R + c / n, hz - R + c % n};
            }
            for (int d = 0; d < 4; d++) {
                int a = c / n + (d == 0 ? 1 : d == 1 ? -1 : 0), b = c % n + (d == 2 ? 1 : d == 3 ? -1 : 0);
                if (a < 0 || b < 0 || a >= n || b >= n || done[a * n + b]) continue;
                int t = STEP;
                for (int y = hy; y >= hy - 1 && t >= 0; y--) {
                    if (w.open(hx - R + a, y, hz - R + b)) continue;
                    int k = w.dig(hx - R + a, y, hz - R + b);
                    t = k < 0 ? -1 : t + k;
                }
                if (t < 0 || cost[c] + t >= cost[a * n + b]) continue;
                cost[a * n + b] = cost[c] + t; from[a * n + b] = c;
            }
        }
    }

    private static boolean toAir(World w, int x, int y, int z) {
        for (int k = 0; k <= UP; k++) {
            if (k > 0 && !w.open(x, y + k, z)) return false;
            if (w.air(x, y + k, z)) return true;
        }
        return false;
    }
}
