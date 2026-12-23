package mcb.gather;

import static mcb.gather.FakeGround.Kind.AIR;
import static mcb.gather.FakeGround.Kind.LAVA;
import static mcb.gather.FakeGround.Kind.MAGMA;
import static mcb.gather.FakeGround.Kind.MUD;
import static mcb.gather.FakeGround.Kind.PLANT;
import static mcb.gather.FakeGround.Kind.STONE;
import static mcb.gather.FakeGround.Kind.WATER;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** The walk-back cell beside a 3 by 3 box whose floor is at y 64, x and z 0..2. */
class WalkBackTest {
    static final Cell BOX = new Cell(0, 64, 0);
    static final Cell HOME = new Cell(-2, 64, 1);

    static Cell choose(Ground g) { return WalkBack.cell(g, HOME, BOX, 3, 3); }

    static void assertCanStandAt(FakeGround g, Cell c) {
        assertTrue(g.fullTop(c.x(), c.y() - 1, c.z()), "no floor under " + c);
        for (int y = c.y(); y <= c.y() + 1; y++) {
            assertFalse(g.collides(c.x(), y, c.z()) || g.fluid(c.x(), y, c.z()), "no room at " + c);
        }
    }

    static void assertDry(FakeGround g, Cell c) {
        assertFalse(WalkBack.nearWater(g, c), "water within 2 of " + c);
    }

    // the home must be a cell one can stand on

    @Test
    void aHomeInTheAirMovesToACellWithGround() {
        // seen: the cell at the box floor's height is 2 above the ground
        FakeGround g = new FakeGround().set(-2, 63, 1, AIR).set(-2, 62, 1, AIR);
        Cell c = choose(g);
        assertNotEquals(HOME, c);
        assertCanStandAt(g, c);
    }

    @Test
    void aHomeWithNoRoomForTheHeadMoves() {
        FakeGround g = new FakeGround().set(-2, 65, 1, STONE);
        Cell c = choose(g);
        assertNotEquals(HOME, c);
        assertCanStandAt(g, c);
    }

    // the home is chosen away from water

    @Test
    void aHomeBesideAPondMovesToADryCell() {
        FakeGround g = new FakeGround().set(-4, 63, 1, WATER);   // 2 sideways, at the ground under the feet
        Cell c = choose(g);
        assertNotEquals(HOME, c);
        assertCanStandAt(g, c);
        assertDry(g, c);
    }

    @Test
    void waterAtTheFeetsHeightCountsToo() {
        FakeGround g = new FakeGround().set(-2, 64, 3, WATER);
        Cell c = choose(g);
        assertNotEquals(HOME, c);
        assertDry(g, c);
    }

    /** Water under the box's corners: every cell within 2 of its sides is wet, cells 3 out are not. */
    static FakeGround wetWithin2() {
        return new FakeGround().set(0, 63, 0, WATER).set(2, 63, 0, WATER).set(0, 63, 2, WATER).set(2, 63, 2, WATER);
    }

    @Test
    void theDryCellMayBe3OutFromTheBox() {
        assertEquals(new Cell(-3, 64, 1), choose(wetWithin2()));
    }

    // no walk-back cell on mud

    @Test
    void noHomeOnMud() {
        FakeGround g = new FakeGround();
        for (int x = -3; x <= -1; x++) for (int z = 0; z <= 2; z++) g.set(x, 63, z, MUD);
        Cell c = choose(g);
        assertNotEquals(HOME, c);
        assertCanStandAt(g, c);
        assertFalse(g.mud(c.x(), c.y() - 1, c.z()), "on mud: " + c);
    }

    // nor on magma, nor within 2 of lava while another cell will do

    @Test
    void noHomeOnMagma() {
        FakeGround g = new FakeGround();
        for (int x = -3; x <= -1; x++) for (int z = 0; z <= 2; z++) g.set(x, 63, z, MAGMA);
        Cell c = choose(g);
        assertCanStandAt(g, c);
        assertFalse(g.magma(c.x(), c.y() - 1, c.z()), "on magma: " + c);
    }

    @Test
    void aHomeBesideLavaMovesAway() {
        FakeGround g = new FakeGround().set(-4, 63, 1, LAVA);
        Cell c = choose(g);
        assertNotEquals(HOME, c);
        for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) assertNotEquals(LAVA, g.at(c.x() + x, 63, c.z() + z), "lava within 2 of " + c);
    }

    @Test
    void theChoiceOnTheWayBackStaysOffMagma() {
        FakeGround g = new FakeGround();
        for (int x = -2; x <= -1; x++) for (int z = -2; z <= 4; z++) g.set(x, 63, z, MAGMA);
        Cell c = again(g, choose(g));
        assertFalse(g.magma(c.x(), c.y() - 1, c.z()), "on magma: " + c);
    }

    @Test
    void aHomeInAnUnloadedChunkStays() {
        // nothing to judge it by (here it would look as if in the air)
        assertEquals(HOME, choose(new FakeGround().set(-2, 63, 1, AIR).unload(-2, 1)));
    }

    // the choice made again on the way back (WalkBack.besideBox), and its test for a cell (roomAndFloor)

    static Cell again(Ground g, Cell old) { return WalkBack.besideBox(g, old, BOX, 3, 3, c -> false); }

    @Test
    void theWayBackTakesTheNearestCellWithin2OfTheBox() {
        assertEquals(new Cell(-2, 64, 1), again(new FakeGround(), new Cell(-6, 64, 1)));
    }

    @Test
    void theWayBackNeverTakesACellInTheBox() {
        Cell c = again(new FakeGround(), new Cell(1, 64, 1));
        assertFalse(c.x() >= 0 && c.x() <= 2 && c.z() >= 0 && c.z() <= 2, "in the box: " + c);
    }

    @Test
    void theWayBackPassesOverASkippedCell() {
        Cell skipped = new Cell(-2, 64, 1);
        Cell c = WalkBack.besideBox(new FakeGround(), new Cell(-6, 64, 1), BOX, 3, 3, skipped::equals);
        assertNotEquals(skipped, c);
        assertEquals(-2, c.x(), "not the next nearest: " + c);
    }

    @Test
    void theWayBackPrefersTheBoxFloorsLevelToANearerCellOneUp() {
        FakeGround g = new FakeGround().set(-2, 64, 1, STONE);   // one can stand on it, at y 65
        Cell c = again(g, new Cell(-2, 65, 1));
        assertEquals(64, c.y(), "one up: " + c);
    }

    @Test
    void theWayBackGoesOneUpWhenNoCellAtTheFloorsLevelWillDo() {
        FakeGround g = new FakeGround();
        for (int x = -2; x <= 4; x++) for (int z = -2; z <= 4; z++) g.set(x, 64, z, STONE);
        assertEquals(new Cell(-2, 65, 1), again(g, new Cell(-6, 64, 1)));
    }

    @Test
    void theWayBackHasNoCellBesideABoxHangingInTheAir() {
        FakeGround g = new FakeGround() {
            @Override Kind base(int x, int y, int z) { return Kind.AIR; }
        };
        assertNull(again(g, HOME));
    }

    static boolean roomAndFloorAtHome(FakeGround g) { return WalkBack.roomAndFloor(g, HOME); }

    @Test
    void roomAndFloorTakesACellOnFlatGroundAlsoWithAPlantInIt() {
        assertTrue(roomAndFloorAtHome(new FakeGround()));
        assertTrue(roomAndFloorAtHome(new FakeGround().set(-2, 64, 1, PLANT)));
    }

    @Test
    void roomAndFloorNeedsAFullTopUnderTheFeet() {
        assertFalse(roomAndFloorAtHome(new FakeGround().set(-2, 63, 1, AIR)));
    }

    @Test
    void roomAndFloorNeedsTheFeetAndHeadCellsFree() {
        assertFalse(roomAndFloorAtHome(new FakeGround().set(-2, 64, 1, STONE)), "a block at the feet");
        assertFalse(roomAndFloorAtHome(new FakeGround().set(-2, 65, 1, STONE)), "a block at the head");
    }

    @Test
    void roomAndFloorTakesNoFluid() {
        assertFalse(roomAndFloorAtHome(new FakeGround().set(-2, 64, 1, WATER)), "water at the feet");
        assertFalse(roomAndFloorAtHome(new FakeGround().set(-2, 65, 1, WATER)), "water at the head");
    }

    // the second choice keeps the first one's rules: dry and off mud

    @Test
    void theChoiceOnTheWayBackStaysDry() {
        FakeGround g = wetWithin2();
        Cell first = choose(g);   // 3 out, dry
        assertEquals(first, again(g, first));
    }

    @Test
    void theChoiceOnTheWayBackStaysOffMud() {
        FakeGround g = new FakeGround();
        for (int x = -2; x <= -1; x++) for (int z = -2; z <= 4; z++) g.set(x, 63, z, MUD);
        Cell c = again(g, choose(g));
        assertFalse(g.mud(c.x(), c.y() - 1, c.z()), "on mud: " + c);
    }

    @Test
    void aCellOneUpBesideWaterIsNotDry() {
        // a block to stand on by the pond: from up there the water at o.y - 1 is two below the feet, and it is still beside water
        FakeGround g = wetWithin2().set(-2, 64, 1, FakeGround.Kind.STONE);
        assertEquals(new Cell(-3, 64, 1), again(g, new Cell(-2, 65, 1)));
    }

    @Test
    void theWayBackTakesADryCellWithin2BeforeOne3Out() {
        // wet on the west side only: the old spot is 3 out there, dry cells within 2 are further from it
        FakeGround g = new FakeGround().set(-3, 63, 1, WATER);
        Cell c = again(g, new Cell(-6, 64, 1));
        assertDry(g, c);
        assertTrue(c.x() >= -2 && c.x() <= 4 && c.z() >= -2 && c.z() <= 4, "3 out: " + c);
    }

    // with no dry cell off mud within reach, the bot still gets the cell it got before, never none

    static final Cell OLD = new Cell(-6, 64, 1);
    static final Cell BEFORE = new Cell(-2, 64, 1);   // the nearest to OLD with room and a floor, within 2

    /** Flat ground of {@code floor}, with water under every third column each way if {@code wet}. */
    static FakeGround flat(FakeGround.Kind floor, boolean wet) {
        FakeGround g = new FakeGround();
        for (int x = -8; x <= 10; x++) for (int z = -8; z <= 10; z++) {
            g.set(x, 63, z, floor);
            if (wet && Math.floorMod(x, 3) == 0 && Math.floorMod(z, 3) == 0) g.set(x, 62, z, WATER).set(x, 63, z, WATER);
        }
        return g;
    }

    @Test
    void withEveryCellByWaterTheWayBackKeepsItsOldChoice() {
        FakeGround g = flat(STONE, true);
        assertTrue(WalkBack.nearWater(g, BEFORE));
        assertEquals(BEFORE, again(g, OLD));
    }

    @Test
    void withMudEverywhereTheWayBackKeepsItsOldChoice() {
        assertEquals(BEFORE, again(flat(MUD, false), OLD));
    }

    @Test
    void withMudAndWaterEverywhereTheWayBackKeepsItsOldChoice() {
        FakeGround g = flat(MUD, true);
        assertTrue(WalkBack.nearWater(g, BEFORE));
        assertEquals(BEFORE, again(g, OLD));
    }

    @Test
    void withNoDryCellTheWayBackStillKeepsOffMud() {
        FakeGround g = flat(MUD, true).set(4, 63, 2, STONE);   // the one floor that is not mud, by water like the rest
        assertEquals(new Cell(4, 64, 2), again(g, OLD));
    }

    @Test
    void theWayBackWithNothingWithin2StillHasNoCell() {
        // a box hanging in the air, with ground only 3 out: the caller pillars up to a cell beside it, as before
        FakeGround g = new FakeGround() {
            @Override Kind base(int x, int y, int z) { return x == -3 && y == 63 ? Kind.STONE : Kind.AIR; }
        };
        assertNull(again(g, OLD));
    }

    @Test
    void aSkippedDryCellGivesAWetOneRatherThanNone() {
        FakeGround g = wetWithin2();
        Cell c = WalkBack.besideBox(g, OLD, BOX, 3, 3, q -> !WalkBack.nearWater(g, q));
        assertEquals(BEFORE, c);
    }
}
