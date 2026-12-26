package mcb.gather;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class WaterExitTest {
    /** Rock everywhere (not to be dug), but the cells named: '~' water, '.' air, 's' sand. */
    private static WaterExit.World world(Map<String, Character> m) {
        return new WaterExit.World() {
            char at(int x, int y, int z) { return m.getOrDefault(x + " " + y + " " + z, '#'); }
            @Override public boolean open(int x, int y, int z) { return at(x, y, z) == '~' || at(x, y, z) == '.'; }
            @Override public boolean air(int x, int y, int z) { return at(x, y, z) == '.'; }
            @Override public int dig(int x, int y, int z) { return at(x, y, z) == 's' ? 75 : -1; }
        };
    }
    private static Map<String, Character> pocket() {
        Map<String, Character> m = new HashMap<>();
        for (int y = 59; y <= 60; y++) { m.put("0 " + y + " 0", '~'); m.put("-1 " + y + " 0", '~'); }
        m.put("-1 60 1", '~'); m.put("-1 61 1", '~'); m.put("-1 62 1", '.');
        return m;
    }

    @Test void roundTheCornerAndThroughTheSand() {
        Map<String, Character> m = pocket(); m.put("-1 59 1", 's');
        assertArrayEquals(new int[] {-1, 0}, WaterExit.next(world(m), 0, 60, 0), "never across the corner");
        assertArrayEquals(new int[] {-1, 1}, WaterExit.next(world(m), -1, 60, 0), "then the sand under the opening");
    }

    @Test void noWayOutWhereNothingMayBeDug() { assertNull(WaterExit.next(world(pocket()), 0, 60, 0)); }

    @Test void anOpenWayIsTakenBeforeAShorterOneThroughSand() {
        Map<String, Character> m = pocket(); m.put("-1 59 1", 's');
        for (int x = 1; x <= 3; x++) for (int y = 59; y <= 60; y++) m.put(x + " " + y + " 0", '~');
        m.put("3 61 0", '.');
        assertArrayEquals(new int[] {1, 0}, WaterExit.next(world(m), 0, 60, 0));
    }
}
