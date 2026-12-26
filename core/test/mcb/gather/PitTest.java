package mcb.gather;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class PitTest {
    /** Ground up to y = 63 (feet at 64), with holes; {@code water}: open cells that hold water. */
    private static Pit.World world(Set<List<Integer>> holes, Set<List<Integer>> water) {
        return new Pit.World() {
            @Override public boolean open(int x, int y, int z) { return y > 63 || holes.contains(List.of(x, y, z)); }
            @Override public boolean water(int x, int y, int z) { return water.contains(List.of(x, y, z)); }
        };
    }
    private static Set<List<Integer>> shaft(int bottom) {
        Set<List<Integer>> h = new HashSet<>();
        for (int y = bottom; y <= 63; y++) h.add(List.of(0, y, 0));
        return h;
    }

    @Test void aShaftTwoDeepIsAPit() { assertTrue(Pit.shutIn(world(shaft(62), Set.of()), 0, 62, 0)); }

    @Test void oneDeepIsNot() { assertFalse(Pit.shutIn(world(shaft(63), Set.of()), 0, 63, 0)); }

    @Test void openGroundIsNot() { assertFalse(Pit.shutIn(world(Set.of(), Set.of()), 0, 64, 0)); }

    @Test void aShaftWithStepsIsNot() {
        Set<List<Integer>> h = shaft(61);
        for (int y = 62; y <= 63; y++) h.add(List.of(1, y, 0));
        h.add(List.of(2, 63, 0));
        assertFalse(Pit.shutIn(world(h, Set.of()), 0, 61, 0));
    }

    @Test void aShaftFullOfWaterIsNot() {
        Set<List<Integer>> h = shaft(58);
        assertFalse(Pit.shutIn(world(h, h), 0, 58, 0), "up through the water and out over the edge");
    }

    @Test void aSmallCaveIsAPit() {
        Set<List<Integer>> h = new HashSet<>();
        for (int x = 0; x < 3; x++) for (int z = 0; z < 3; z++) for (int y = 50; y <= 52; y++) h.add(List.of(x, y, z));
        assertTrue(Pit.shutIn(world(h, Set.of()), 1, 50, 1));
    }
}
