package mcb.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class HuntTravelTest {
    private final HuntTravel t = new HuntTravel(1800, 600);

    private static Cell at(int x, int y) { return new Cell(x, y, 0); }

    @Test void underGroundItGoesUpItsColumnOnce() {
        assertEquals(new Cell(0, 70, 0), t.climbTo(at(0, 50), 70));
        assertEquals(new Cell(0, 70, 0), t.climbTo(at(3, 60), 70));
        assertNull(t.climbTo(at(3, 69), 70), "up");
        assertNull(t.climbTo(at(40, 72), 90), "under a hill later: travel on");
    }

    @Test void onTopFromTheStartItNeverClimbs() {
        assertNull(t.climbTo(at(0, 70), 72));
        assertNull(t.climbTo(at(40, 72), 90));
    }

    @Test void aSheepMidClimbLeavesNoOldColumn() {
        assertNotNull(t.climbTo(at(0, 50), 70));
        t.interrupt();
        assertEquals(new Cell(30, 75, 0), t.climbTo(at(30, 55), 75));
        t.interrupt();
        assertNull(t.climbTo(at(60, 70), 72), "came out on top meanwhile");
    }

    @Test void gettingNoHigherItGivesUp() {
        for (int i = 0; i < 600; i++) assertNotNull(t.climbTo(at(0, 50), 70), "tick " + i);
        assertNull(t.climbTo(at(0, 50), 70));
        assertNull(t.climbTo(at(9, 40), 70), "and does not try again");
    }

    @Test void theClimbHasACapHoweverItCreepsUp() {
        int i = 0;
        while (t.climbTo(at(0, i / 100), 200) != null) i++;
        assertEquals(1800, i);
    }

    @Test void sheepAreOnlySoughtInTheOverworld() {
        assertTrue(HuntTravel.sheepIn("minecraft:overworld"));
        assertFalse(HuntTravel.sheepIn("minecraft:the_nether"));
        assertFalse(HuntTravel.sheepIn("minecraft:the_end"));
    }
}
