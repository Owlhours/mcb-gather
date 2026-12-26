package mcb.gather;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.PriorityQueue;

/**
 * The way out of lava by the player's own keys. Baritone makes no path that starts in lava: with lava on all four
 * sides the bot stood there until it was dead (61 ticks). In lava a player moves 0.04 blocks a tick and loses 4 health every 10, so it
 * swims at once and to the nearest bank: the search goes over the lava's surface, from column to column.
 */
public final class LavaWay {
    private LavaWay() { }

    public static final int OPEN = 0, LAVA = 1, WATER = 2, SOLID = 3;
    /** What is in a cell: {@link #OPEN} nothing to collide with and no fluid, {@link #LAVA}, {@link #WATER}, {@link #SOLID}. */
    public interface Land { int at(int x, int y, int z); }

    /** Farther than this nobody gets out alive. */
    static final int R = 8;

    /** The cells to swim over, first to last; the last one is the bank (the cell the feet end up in), null: no bank within {@link #R}. */
    public static List<int[]> out(Land l, int x, int y, int z) {
        // the surface over the player
        int top = y;
        if (l.at(x, top, z) != LAVA && l.at(x, top - 1, z) == LAVA) top--;
        while (top < y + 16 && l.at(x, top + 1, z) == LAVA) top++;
        int n = 2 * R + 1;
        double[] cost = new double[n * n];
        int[] from = new int[n * n];
        int[] bankY = new int[n * n];
        Arrays.fill(cost, Double.MAX_VALUE);
        Arrays.fill(from, -1);
        Arrays.fill(bankY, NONE);
        PriorityQueue<double[]> q = new PriorityQueue<>((a, b) -> Double.compare(a[0], b[0]));
        int s = R * n + R;
        cost[s] = 0;
        q.add(new double[] {0, s});
        while (!q.isEmpty()) {
            double[] e = q.poll();
            int i = (int) e[1], dx = i % n - R, dz = i / n - R;
            if (e[0] > cost[i]) continue;
            if (bankY[i] != NONE) {
                List<int[]> way = new ArrayList<>();
                for (int k = i; k != s; k = from[k]) way.add(0, new int[] {x + k % n - R, k == i ? bankY[i] : top, z + k / n - R});
                return way;
            }
            for (int d = 0; d < 8; d++) {
                int ax = dx + DX[d], az = dz + DZ[d];
                if (Math.abs(ax) > R || Math.abs(az) > R) continue;
                if (d >= 4 && (!passable(l, x + dx, top, z + az) || !passable(l, x + ax, top, z + dz))) continue;   // (not round a solid corner)
                int cx = x + ax, cz = z + az, j = (az + R) * n + ax + R;
                double c = e[0] + (d < 4 ? 1 : 1.4142);
                int bank = bank(l, cx, top, cz);
                if (bank == NONE && !(l.at(cx, top, cz) == LAVA && l.at(cx, top + 1, cz) != SOLID)) continue;
                if (bank != NONE && bank > top) c += 0.3;   // (a step up takes a moment longer than a level shore)
                if (c >= cost[j]) continue;
                cost[j] = c;
                from[j] = i;
                bankY[j] = bank;
                q.add(new double[] {c, j});
            }
        }
        return null;
    }

    private static final int[] DX = {1, -1, 0, 0, 1, 1, -1, -1}, DZ = {0, 0, 1, -1, 1, -1, 1, -1};
    private static final int NONE = Integer.MIN_VALUE;

    private static boolean passable(Land l, int x, int top, int z) { return l.at(x, top, z) != SOLID && l.at(x, top + 1, z) != SOLID; }

    /** The height of the feet on the bank in this column, reached from lava whose top cell is {@code top}; NONE: no bank. */
    private static int bank(Land l, int x, int top, int z) {
        int k = l.at(x, top, z);
        if (k == WATER) return top;
        // one up, on a block level with the lava (higher the player does not come out of it)
        if (k == SOLID) return l.at(x, top + 1, z) == OPEN && l.at(x, top + 2, z) == OPEN ? top + 1 : NONE;
        if (k != OPEN || l.at(x, top + 1, z) == SOLID) return NONE;
        for (int y = top - 1; y >= top - 3; y--) {   // (a shore below the surface: at most three down)
            int b = l.at(x, y, z);
            if (b == SOLID || b == WATER) return b == WATER ? y : y + 1;
            if (b == LAVA) return NONE;
        }
        return NONE;
    }
}
