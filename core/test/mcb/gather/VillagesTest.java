package mcb.gather;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import org.junit.jupiter.api.Test;

class VillagesTest {
    /** A made-up seed: the village of a region is found from a place near it, and only that one. */
    @Test void theSeedTellsWhereVillagesStand() {
        assertArrayEquals(new int[] {10, 55}, Villages.near(12345, 7, 55, 6).get(0));
        assertArrayEquals(new int[] {21, 5}, Villages.near(12345, 21, 0, 6).get(0));
        assertEquals(1, Villages.near(12345, 21, 11, Villages.REACH).size());
    }

    @Test void nearestFirstAndWithinTheRadius() {
        List<int[]> l = Villages.near(12345, -20, 35, 60);
        assertTrue(l.size() > 4);
        long last = 0;
        for (int[] c : l) {
            long d = (long) (c[0] + 20) * (c[0] + 20) + (long) (c[1] - 35) * (c[1] - 35);
            assertTrue(d >= last && d <= 3600);
            last = d;
        }
    }
}
