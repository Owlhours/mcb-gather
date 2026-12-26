package mcbc.gather;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Stripping is on unless switched off (-Dmcbc.strip=off). */
class StripDefaultTest {
    @Test void onUnlessSwitchedOff() {
        assertTrue(StripYard.ON);
        assertFalse(StripYard.recipes().isEmpty());
    }
}
