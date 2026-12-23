package mcb.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import mcb.gather.AnswerWait.Placed;
import org.junit.jupiter.api.Test;

class AnswerWaitTest {
    /**
     * Client and server ticks as ClientRate's step mode allows them, in the worst order: the server first runs as far
     * ahead as it may, reads the click before its next tick, and the client has just begun a frame of 10 ticks.
     */
    private static int worst(int lead) {
        int client = 0, server = lead + 1, ticks = 0;
        boolean answered = false, shown = false;
        while (!shown) {
            for (int i = 0; i < AnswerWait.FRAME && client < server + 1; i++) { client++; ticks++; }
            shown = answered;                       // (packets are handled between frames)
            if (client > server) { server++; answered = true; }   // (the server moves only when the client cannot)
        }
        return ticks;
    }

    @Test void longerThanTheLatestAnswer() {
        for (int lead : new int[] {2, 4, 8, 16}) assertTrue(AnswerWait.late(lead) >= worst(lead), "lead " + lead + ": " + worst(lead));
        assertTrue(3 < worst(8), "a wait of 3 ticks can end before the answer");
        // (the bound of late()'s comment, lead + 3 + a frame, and half as much again)
        assertEquals(22, AnswerWait.late(2));
        assertEquals(31, AnswerWait.late(8));
    }

    /** With mcbc.clientRate a menu waits for its contents. */
    @Test void aMenuWithoutItsContentsIsNotOpen() {
        assertFalse(AnswerWait.filled(false, 31));
        assertTrue(AnswerWait.filled(true, 31));
    }

    /** clientRate unset: the rule as it was, "there, else the 21st tick gives the spot up". */
    @Test void unsetIsTheOldRule() {
        for (int t = 1; t <= 30; t++) for (boolean settled : new boolean[] {false, true}) {
            assertEquals(Placed.YES, AnswerWait.placed(t, true, settled, 0));
            assertEquals(t > 20 ? Placed.NO : Placed.WAIT, AnswerWait.placed(t, false, settled, 0));
            assertFalse(AnswerWait.dugPending(t, settled, 0));
        }
        assertTrue(AnswerWait.filled(false, 0));
        assertTrue(AnswerWait.furnaceEmpty(1, 0));
    }

    @Test void aPredictedBlockIsNotDownYet() {
        assertEquals(Placed.WAIT, AnswerWait.placed(1, true, false, 31));
        assertEquals(Placed.YES, AnswerWait.placed(8, true, true, 31));
    }

    /** The server said no at tick 7: the block vanishes, and the spot is given up as before. */
    @Test void aRefusedBlock() {
        assertEquals(Placed.WAIT, AnswerWait.placed(7, false, true, 31));
        assertEquals(Placed.WAIT, AnswerWait.placed(20, false, true, 31));
        assertEquals(Placed.NO, AnswerWait.placed(21, false, true, 31));   // (as at 1x, not 31 ticks later)
        assertEquals(Placed.WAIT, AnswerWait.placed(51, false, false, 31));   // (not answered yet)
        assertEquals(Placed.NO, AnswerWait.placed(52, false, false, 31));
    }

    @Test void neverForEver() {
        assertEquals(Placed.WAIT, AnswerWait.placed(51, true, false, 31));
        assertEquals(Placed.YES, AnswerWait.placed(52, true, false, 31));
        assertTrue(AnswerWait.dugPending(200, false, 31));
        assertFalse(AnswerWait.dugPending(201, false, 31));
    }

    @Test void aDugBlockWaitsForTheServer() {
        assertTrue(AnswerWait.dugPending(5, false, 31));
        assertFalse(AnswerWait.dugPending(5, true, 31));
    }

    @Test void theLookForADropWaitsForTheServer() {
        assertFalse(AnswerWait.dropPending(1, false, 0));   // (clientRate unset: as it was)
        assertTrue(AnswerWait.dropPending(22, false, 22));
        assertFalse(AnswerWait.dropPending(23, false, 22));
        assertFalse(AnswerWait.dropPending(1, true, 22));
    }

    @Test void aFurnaceBetweenTwoUpdatesIsNotEmpty() {
        assertFalse(AnswerWait.furnaceEmpty(31, 31));
        assertTrue(AnswerWait.furnaceEmpty(32, 31));
    }
}
