package mcb.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import org.junit.jupiter.api.Test;

class SneakWaitTest {
    /** 40 ticks at most, the hand emptied at the 40th, the click at the next. */
    @Test void neverForEver() {
        int waited = 0, emptied = -1;
        while (SneakWait.more(waited, true)) if (SneakWait.last(++waited)) emptied = waited;
        assertEquals(40, waited);
        assertEquals(40, emptied);
    }

    @Test void notAtAllWhenItDoesNotSneak() { assertFalse(SneakWait.more(0, false)); }
}
