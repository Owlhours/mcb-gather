package mcb.gather;

import static org.junit.jupiter.api.Assertions.*;

import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class LavaDigTest {
    private static final int[] AT = {5, 60, 5};

    /** Flat stone below 60, the bot at 5 60 5. */
    private static final class Land implements LavaDig.World {
        final Map<String, Integer> kind = new HashMap<>(), ticks = new HashMap<>();
        Land set(int k, int x, int y, int z) { kind.put(x + " " + y + " " + z, k); return this; }
        Land hard(int t, int x, int y, int z) { ticks.put(x + " " + y + " " + z, t); return this; }
        /** A ring of stone round it, three high. */
        Land cage() { for (int y = 60; y < 63; y++) for (int x = 4; x < 7; x++) for (int z = 4; z < 7; z++) if (x != 5 || z != 5) set(LavaWay.SOLID, x, y, z); return this; }
        @Override public int at(int x, int y, int z) { return kind.getOrDefault(x + " " + y + " " + z, y < 60 ? LavaWay.SOLID : LavaWay.OPEN); }
        @Override public int dig(int x, int y, int z) { return ticks.getOrDefault(x + " " + y + " " + z, 23); }
    }

    @Test void onOpenGroundItWalks() {
        Land l = new Land().set(LavaWay.LAVA, 5, 62, 5);
        LavaDig.Step s = LavaDig.next(l, AT, 5, 60, 5, false);
        assertNotNull(s); assertNull(s.shut()); assertFalse(s.there());
    }

    @Test void inACageThereIsNoWayOnFoot() { assertNull(LavaDig.next(new Land().cage().set(LavaWay.LAVA, 5, 62, 5), AT, 5, 60, 5, false)); }

    @Test void itDigsHeadFirstThroughTheSofterSide() {
        Land l = new Land().cage().set(LavaWay.LAVA, 5, 62, 5).hard(8, 4, 60, 5).hard(8, 4, 61, 5);
        LavaDig.Step s = LavaDig.next(l, AT, 5, 60, 5, true);
        assertArrayEquals(new int[] {4, 61, 5}, s.shut());
        l.set(LavaWay.OPEN, 4, 61, 5);
        assertArrayEquals(new int[] {4, 60, 5}, LavaDig.next(l, AT, 5, 60, 5, true).shut());
        l.set(LavaWay.OPEN, 4, 60, 5);
        s = LavaDig.next(l, AT, 5, 60, 5, true);
        assertNull(s.shut()); assertEquals(4, s.x()); assertEquals(5, s.z());
    }

    @Test void whatStaysIsNotDug() {
        Land l = new Land().cage().set(LavaWay.LAVA, 5, 62, 5);
        for (int y = 60; y < 63; y++) for (int x = 4; x < 7; x++) for (int z = 4; z < 7; z++) l.hard(-1, x, y, z);
        assertNull(LavaDig.next(l, AT, 5, 60, 5, true));
        l.hard(23, 6, 60, 5).hard(23, 6, 61, 5);
        assertEquals(6, LavaDig.next(l, AT, 5, 60, 5, true).x());
    }

    @Test void notTowardsMoreLava() {
        Land l = new Land().cage().set(LavaWay.LAVA, 5, 62, 5);
        for (int x : new int[] {3, 7}) for (int y = 60; y < 62; y++) l.set(LavaWay.LAVA, x, y, 5);
        for (int y = 60; y < 62; y++) l.set(LavaWay.LAVA, 5, y, 3);
        assertEquals(6, LavaDig.next(l, AT, 5, 60, 5, true).z());
    }

    @Test void aCornerOfTheSameHoleIsNoWayOut() {
        // a hole two cells long: the dry one is no end of the way, the ground beyond the soft side is
        Land l = new Land().cage().set(LavaWay.LAVA, 5, 62, 5);
        for (int y = 60; y < 63; y++) for (int x = 4; x < 7; x++) l.set(LavaWay.SOLID, x, y, 7);
        for (int y = 60; y < 62; y++) l.set(LavaWay.OPEN, 5, y, 6).hard(5, 4, y, 5);
        assertEquals(4, LavaDig.next(l, AT, 5, 60, 5, true).x());
    }

    @Test void dryItDoesNotGoThroughLava() {
        Land l = new Land().cage();
        for (int y = 60; y < 63; y++) l.set(LavaWay.OPEN, 4, y, 5).set(LavaWay.LAVA, 4, y, 5);
        assertNull(LavaDig.next(l, AT, 5, 60, 5, false));
        l.set(LavaWay.LAVA, 5, 60, 5);
        assertEquals(4, LavaDig.next(l, AT, 5, 60, 5, false).x());
    }

    /** Real client: it opened the two upper blocks and stood in the lava before the lowest one. */
    @Test void levelOutBeforeUpAndOver() {
        Land l = new Land().cage().set(LavaWay.LAVA, 5, 62, 5);
        for (int i = 0; i < 2; i++) {
            LavaDig.Step s = LavaDig.next(l, AT, 5, 60, 5, true);
            assertEquals(61 - i, s.shut()[1]); assertEquals(60, s.y());
            l.set(LavaWay.OPEN, s.shut()[0], s.shut()[1], s.shut()[2]);
        }
    }

    @Test void notUpIntoWaterOutOfLava() {
        Land l = new Land().cage().set(LavaWay.LAVA, 5, 60, 5);
        for (int x : new int[] {4, 6}) for (int y = 61; y < 63; y++) l.set(LavaWay.OPEN, x, y, 5);
        l.set(LavaWay.WATER, 4, 61, 5);
        assertEquals(6, LavaDig.next(l, AT, 5, 60, 5, false).x());
    }

    @Test void itEndsFarFromWhereItBegan() {
        Land l = new Land();
        assertTrue(LavaDig.next(l, AT, 8, 60, 5, false).there());
        assertFalse(LavaDig.next(l, AT, 7, 60, 5, false).there());
        assertEquals(8, LavaDig.next(l, AT, 7, 60, 5, false).x());
    }
}
