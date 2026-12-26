package mcb.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** A named farm's box (protected like the base) and what a sugar cane harvest breaks in it. */
class FarmTest {
    private static Farm farm(int x0, int y0, int z0, int x1, int y1, int z1) {
        return Farm.of("row", Farm.CANE, new Cell(x0, y0, z0), new Cell(x1, y1, z1));
    }

    /** A column of cane from y {@code base}, {@code height} high. */
    private static void plant(Set<Cell> cane, int x, int base, int z, int height) {
        for (int i = 0; i < height; i++) cane.add(new Cell(x, base + i, z));
    }

    private static CaneHarvest.World world(Set<Cell> cane) {
        return (x, y, z) -> cane.contains(new Cell(x, y, z));
    }

    @Test
    void cornersInAnyOrderAndTheBoxIsInclusive() {
        Farm f = farm(23, 153, 1, 0, 150, 0);
        assertEquals(farm(0, 150, 0, 23, 153, 1), f);
        for (int[] c : new int[][] {{0, 150, 0}, {23, 153, 1}, {5, 151, 0}}) assertTrue(f.contains(c[0], c[1], c[2]));
        for (int[] c : new int[][] {{-1, 150, 0}, {24, 150, 0}, {0, 149, 0}, {0, 154, 0}, {0, 150, -1}, {0, 150, 2}}) assertFalse(f.contains(c[0], c[1], c[2]));
        assertTrue(f.near(-2, 151, 0, 2));
        assertFalse(f.near(-3, 151, 0, 2));
    }

    @Test
    void theFarmAtACell() {
        Farm a = farm(0, 0, 0, 3, 3, 3), b = Farm.of("far", Farm.CANE, new Cell(10, 0, 10), new Cell(12, 3, 12));
        assertEquals(b, Farm.at(List.of(a, b), 11, 1, 12));
        assertNull(Farm.at(List.of(a, b), 5, 1, 5));
        assertNull(Farm.at(List.of(), 0, 0, 0));
    }

    @Test
    void whatHoldsTheCanesUpIsKeptToo() {
        Farm canesOnly = farm(0, 151, 0, 23, 153, 0);   // (sugarcane-world.pre: sand at y 150, water at z 1, its wall at z 2)
        Farm k = canesOnly.kept();
        assertEquals("row", k.name());
        assertTrue(k.contains(5, 150, 0), "the sand");
        assertTrue(k.contains(5, 149, 0), "the floor under the sand");
        assertTrue(k.contains(5, 150, 1), "the water");
        assertTrue(k.contains(5, 149, 1), "under the water");
        assertTrue(k.contains(5, 150, 2), "the water's wall");
        assertTrue(k.contains(24, 150, 1) && k.contains(-1, 150, 1), "its ends");
        assertFalse(k.contains(5, 150, 3));
        assertFalse(k.contains(26, 150, 0));
        assertFalse(k.contains(5, 147, 0));
        assertFalse(k.contains(5, 155, 0));
        assertFalse(canesOnly.contains(5, 150, 0), "the harvest's box is the named one");
    }

    @Test
    void aBoxOverlapsByOneCell() {
        Farm f = farm(0, 10, 0, 3, 12, 3);
        assertTrue(f.overlaps(3, 12, 3, 5, 5, 5));
        assertTrue(f.overlaps(-4, 6, -4, 5, 5, 5));
        assertTrue(f.overlaps(-10, 0, -10, 30, 30, 30));
        assertFalse(f.overlaps(4, 10, 0, 2, 2, 2));
        assertFalse(f.overlaps(-2, 10, 0, 2, 2, 2));
        assertFalse(f.overlaps(0, 13, 0, 2, 2, 2));
        assertFalse(f.overlaps(0, 8, 0, 2, 2, 2));
        assertFalse(f.overlaps(0, 10, 4, 2, 2, 2));
    }

    @Test
    void namesKindsAndSize() {
        assertNull(farm(0, 0, 0, 63, 15, 63).problem());
        assertNotNull(farm(0, 0, 0, 64, 1, 0).problem());
        assertNotNull(farm(0, 0, 0, 0, 16, 0).problem());
        assertNotNull(farm(0, 0, 0, 0, 1, 64).problem());
        assertNotNull(farm(-2_000_000_000, 0, 0, 2_000_000_000, 1, 0).problem());
        assertNotNull(Farm.of("a b", Farm.CANE, new Cell(0, 0, 0), new Cell(1, 1, 1)).problem());
        assertNotNull(Farm.of("pen", "cow", new Cell(0, 0, 0), new Cell(1, 1, 1)).problem());
    }

    @Test
    void savedAndReadBack() {
        Farm f = farm(-3, 62, -40, 5, 66, -38);
        assertEquals(f, Farm.decode("row", f.encode()));
        assertNull(Farm.decode("row", "cane 1 2 3"));
        assertNull(Farm.decode("row", "cane 1 2 3 4 5 x"));
        assertNull(Farm.decode("row", "cane 0 0 0 900 0 0"));
    }

    @Test
    void neverABottomBlockAndOneBreakPerColumn() {
        Set<Cell> cane = new HashSet<>();
        plant(cane, 0, 151, 0, 1);
        plant(cane, 1, 151, 0, 2);
        plant(cane, 2, 151, 0, 3);
        Farm f = farm(0, 150, 0, 23, 153, 1);
        assertEquals(List.of(new Cell(1, 152, 0), new Cell(2, 152, 0)), CaneHarvest.breaks(f, world(cane)));
        assertFalse(CaneHarvest.mayBreak(f, world(cane), 2, 151, 0));
        assertTrue(CaneHarvest.mayBreak(f, world(cane), 2, 153, 0));
        cane.remove(new Cell(2, 152, 0));   // (broken: the one above it falls by itself and is no target while it hangs)
        assertEquals(List.of(new Cell(1, 152, 0)), CaneHarvest.breaks(f, world(cane)));
    }

    @Test
    void onlyInTheBoxAndTheBottomMayLieUnderIt() {
        Set<Cell> cane = new HashSet<>();
        plant(cane, 0, 151, 0, 3);
        plant(cane, 9, 151, 0, 3);
        Farm upper = farm(0, 152, 0, 3, 153, 0);
        assertEquals(List.of(new Cell(0, 152, 0)), CaneHarvest.breaks(upper, world(cane)));
        assertFalse(CaneHarvest.mayBreak(upper, world(cane), 9, 152, 0));
        assertEquals(List.of(), CaneHarvest.breaks(farm(0, 150, 0, 3, 151, 0), world(cane)));
    }

    @Test
    void twentyFourPlantsGiveTheRestOfEachColumn() {
        Set<Cell> cane = new HashSet<>();   // (sugarcane-world.pre: 8 each of height 1, 2, 3)
        for (int x = 0; x < 24; x++) plant(cane, x, 151, 0, 1 + x / 8);
        Farm f = farm(0, 150, 0, 23, 153, 1);
        assertEquals(16, CaneHarvest.breaks(f, world(cane)).size());
        for (Cell c : CaneHarvest.breaks(f, world(cane))) assertEquals(152, c.y());
    }

    @Test
    void nearestFirst() {
        List<Cell> c = List.of(new Cell(0, 152, 0), new Cell(5, 152, 0), new Cell(7, 152, 0));
        assertEquals(new Cell(5, 152, 0), CaneHarvest.nearest(c, 5.5, 151.6, -2.5));
        assertEquals(new Cell(0, 152, 0), CaneHarvest.nearest(c, -4, 151.6, 0.5));
        assertNull(CaneHarvest.nearest(List.of(), 0, 0, 0));
    }
}
