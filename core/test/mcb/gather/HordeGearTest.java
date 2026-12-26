package mcb.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class HordeGearTest {
    /** A zombie's 4.5 as measured on full sets: iron 2.205, diamond 1.1025. */
    @Test void armourAsMeasured() {
        assertEquals(4.5, HordeGear.after(4.5, 0, 0, 0), 1e-9);
        assertEquals(2.205, HordeGear.after(4.5, 15, 0, 0), 1e-9);
        assertEquals(1.1025, HordeGear.after(4.5, 20, 8, 0), 1e-9);
    }

    @Test void enchantmentsCountNotTheMaterialAlone() {
        double plain = HordeGear.blows(20, 20, 12, 0), full = HordeGear.blows(20, 20, 12, 16);
        assertTrue(full > 2.7 * plain, plain + " " + full);
        assertTrue(HordeGear.blows(20, 15, 0, 16) > HordeGear.blows(20, 20, 8, 0), "iron with Protection IV stands more than plain diamond");
    }

    @Test void decidedByWhatItIsNow() {
        assertTrue(HordeGear.sufficient(20, 20, 8, 0, 7, true));
        assertFalse(HordeGear.sufficient(5, 20, 8, 0, 7, true), "badly hurt");
        assertFalse(HordeGear.sufficient(20, 20, 8, 0, 1, true), "its sword broke");
        assertFalse(HordeGear.sufficient(20, 20, 8, 0, 7, false), "nothing heals it");
        assertFalse(HordeGear.sufficient(20, 0, 0, 0, 7, true), "a good sword and no armour");
    }
}
