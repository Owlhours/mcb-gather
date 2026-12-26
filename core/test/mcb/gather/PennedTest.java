package mcb.gather;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Which sheep are somebody's: fenced in. Flat ground at y 63, the animal stands at y 64. */
class PennedTest {
    private final Set<Cell> blocks = new HashSet<>(), fences = new HashSet<>();

    private final Penned.World world = new Penned.World() {
        @Override public boolean solid(int x, int y, int z) { return y <= 63 && !fences.contains(new Cell(x, y, z)) || blocks.contains(new Cell(x, y, z)); }
        @Override public boolean barrier(int x, int y, int z) { return fences.contains(new Cell(x, y, z)); }
    };

    private boolean penned() { return Penned.penned(world, new Cell(0, 64, 0)); }

    /** A square ring of fence r blocks out. */
    private void ring(int r) {
        for (int i = -r; i <= r; i++) for (Cell c : new Cell[] {new Cell(i, 64, -r), new Cell(i, 64, r), new Cell(-r, 64, i), new Cell(r, 64, i)}) fences.add(c);
    }

    @Test void openLandIsFree() { assertFalse(penned()); }

    @Test void aPenHoldsIt() {
        ring(3);
        assertTrue(penned());
    }

    @Test void aPenWithAGapIsNoneABlockBesideTheFenceIsNoGap() {
        ring(3);
        fences.remove(new Cell(3, 64, 0));
        assertFalse(penned());
        fences.add(new Cell(3, 64, 0));
        blocks.add(new Cell(2, 64, 0));   // (from a block beside it the fence is half a block up: out)
        assertTrue(penned(), "a fence stays in the way from one block up too");
    }

    @Test void aFenceLineItCanWalkRoundIsNone() {
        for (int z = -5; z <= 5; z++) fences.add(new Cell(2, 64, z));
        assertFalse(penned());
    }

    /** A wall around x -w..e, z -n..s (inside), from y 64 up {@code high} blocks. */
    private void walls(int w, int e, int n, int s, int high) {
        for (int y = 64; y < 64 + high; y++) {
            for (int x = -w - 1; x <= e + 1; x++) { blocks.add(new Cell(x, y, -n - 1)); blocks.add(new Cell(x, y, s + 1)); }
            for (int z = -n - 1; z <= s + 1; z++) { blocks.add(new Cell(-w - 1, y, z)); blocks.add(new Cell(e + 1, y, z)); }
        }
    }

    /** A fence around the sheep's cell 0,0 as one corner of a w x l inside. */
    private void cornerPen(int w, int l) {
        for (int x = -1; x <= w; x++) { fences.add(new Cell(x, 64, -1)); fences.add(new Cell(x, 64, l)); }
        for (int z = -1; z <= l; z++) { fences.add(new Cell(-1, 64, z)); fences.add(new Cell(w, 64, z)); }
    }

    @Test void aCornerSheepInAFarmPenIsLeft() {
        for (int[] size : new int[][] {{5, 18}, {20, 20}, {64, 64}, {129, 129}}) {
            fences.clear();
            cornerPen(size[0], size[1]);
            assertTrue(penned(), size[0] + " x " + size[1]);
        }
    }

    @Test void solidWallsOrGlassHoldItToo() {
        walls(3, 3, 3, 3, 2);
        assertTrue(penned());
    }

    @Test void aWallOneBlockHighIsHoppedOver() {
        walls(3, 3, 3, 3, 1);
        assertFalse(penned());
    }

    @Test void aFenceOnAStepIsNotSteppedOver() {
        walls(3, 3, 3, 3, 1);
        for (Cell c : java.util.List.copyOf(blocks)) fences.add(new Cell(c.x(), 65, c.z()));
        assertTrue(penned());
    }

    @Test void aPenWiderThanTheReachCountsAsOpenLand() {
        ring(Penned.REACH + 4);
        assertFalse(penned());
    }
}
