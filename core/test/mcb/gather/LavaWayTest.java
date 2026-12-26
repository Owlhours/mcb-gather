package mcb.gather;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;
import org.junit.jupiter.api.Test;

/** The nearest bank, over the lava's surface. */
class LavaWayTest {
    /** Rows north to south, columns west to east, the first char at (0, 0); layers from y = 0 up; outside: solid at y <= 0, open above. */
    private static LavaWay.Land land(String[]... layers) {
        return (x, y, z) -> {
            if (y < 0) return LavaWay.SOLID;
            if (y >= layers.length || z < 0 || z >= layers[y].length || x < 0 || x >= layers[y][z].length()) return y <= 0 ? LavaWay.SOLID : LavaWay.OPEN;
            return switch (layers[y][z].charAt(x)) { case 'L' -> LavaWay.LAVA; case 'w' -> LavaWay.WATER; case '#' -> LavaWay.SOLID; default -> LavaWay.OPEN; };
        };
    }
    private static int[] last(List<int[]> w) { assertNotNull(w); return w.get(w.size() - 1); }

    @Test void lavaOnAllFourSides() {   // the recorded case: a pool of 3 x 3, the player in its middle
        List<int[]> w = LavaWay.out(land(new String[] {"#####", "#LLL#", "#LLL#", "#LLL#", "#####"}), 2, 0, 2);
        assertEquals(2, w.size());
        assertEquals(1, last(w)[1], "the bank is one up, on the ground round the pool");
    }

    @Test void theNearerBankWins() {
        assertArrayEquals(new int[] {7, 1, 1}, last(LavaWay.out(land(new String[] {"########", "#LLLLLL#", "########"}, new String[] {"########", "#      .", "########"}), 5, 0, 1)));
    }

    @Test void notUnderAWall() {   // the near side is a cliff: two blocks up is too high to climb out
        assertArrayEquals(new int[] {0, 1, 1}, last(LavaWay.out(land(new String[] {"######", "#LLLL#", "######"}, new String[] {"######", ".    #", "######"}), 4, 0, 1)));
    }

    @Test void upToTheSurfaceFirst() {   // deep lava: the bank is where the surface is
        String[] deep = {"####", "#LL#", "####"};
        assertEquals(3, last(LavaWay.out(land(deep, deep, deep), 1, 0, 1))[1]);
    }

    @Test void waterIsABank() {
        assertArrayEquals(new int[] {3, 0, 1}, last(LavaWay.out(land(new String[] {"######", "#LLw##", "######"}, new String[] {"######", "#   ##", "######"}), 1, 0, 1)));
    }

    @Test void notThroughASolidCorner() {
        // from (1,1) the open bank at (2,2) lies behind two solid corners that reach over the head
        assertNull(LavaWay.out(land(new String[] {"####", "#L##", "##.#", "####"}, new String[] {"####", "# ##", "##.#", "####"}, new String[] {"####", "# ##", "##.#", "####"}), 1, 0, 1));
    }

    @Test void noBankAtAll() { assertNull(LavaWay.out((x, y, z) -> y <= 0 ? LavaWay.LAVA : LavaWay.OPEN, 0, 0, 0)); }
}
