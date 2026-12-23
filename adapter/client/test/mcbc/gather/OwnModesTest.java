package mcbc.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** Baritone walks and mines unless the own walker or miner is asked for. */
class OwnModesTest {
    @Test void baritoneIsTheDefault() {
        assertEquals("off", OwnModes.mode("mcbc.noSuchSwitch", "MCBC_NO_SUCH_SWITCH", OwnModes.WALK_DEFAULT));
        assertEquals("off", OwnModes.mode("mcbc.noSuchSwitch", "MCBC_NO_SUCH_SWITCH", OwnModes.MINE_DEFAULT));
    }
}
