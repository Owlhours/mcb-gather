package mcb.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/** The base is made of the containers the bot read, within their height range. */
class BaseAreaTest {
    static BaseArea.Container read(int x, int y, int z) { return new BaseArea.Container(new Cell(x, y, z), false, true); }

    static BaseArea.Container unread(int x, int y, int z) { return new BaseArea.Container(new Cell(x, y, z), false, false); }

    @Test
    void aContainerTheBotCouldNotReadMakesNoBase() {
        // the only container is a buried chest far below the treetop the bot spawns on
        BaseArea.Region r = BaseArea.of(new Cell(0, 121, 0), 48, 24, List.of(unread(-18, 91, -7)));
        assertFalse(r.hasBase());
    }

    @Test
    void onlyReadContainersSetTheBounds() {
        BaseArea.Region r = BaseArea.of(new Cell(0, 64, 0), 48, 24, List.of(read(10, 64, 5), unread(30, 40, 20),
            new BaseArea.Container(new Cell(20, 64, 0), true, true),   // the run's own chest at the build site
            read(100, 64, 0)));                                        // a supply container outside the radius
        assertEquals(new BaseArea.Region(true, -24, -24, 34, 29, 40, 80), r);
    }

    @Test
    void theHeightRangeComesFromTheContainersNotFromWhereTheRunStarted() {
        BaseArea.Region r = BaseArea.of(new Cell(0, 100, 0), 48, 24, List.of(read(5, 64, 5), read(6, 70, 5)));
        assertEquals(40, r.yLo());
        assertEquals(86, r.yHi());
    }

    @Test
    void blocksOutsideTheHeightRangeAreNotTheBases() {
        assertFalse(BaseArea.blockInHeights(39, 40, 80));
        assertTrue(BaseArea.blockInHeights(40, 40, 80));
        assertTrue(BaseArea.blockInHeights(80, 40, 80));
        assertFalse(BaseArea.blockInHeights(81, 40, 80));
    }

    @Test
    void aPlayerInATreetopIsNotInTheBase() {
        assertFalse(BaseArea.playerInHeights(100, 40, 80));
        assertFalse(BaseArea.playerInHeights(39.5, 40, 80));
        assertTrue(BaseArea.playerInHeights(40, 40, 80));
        assertTrue(BaseArea.playerInHeights(81, 40, 80));   // standing on the highest block
    }
}
