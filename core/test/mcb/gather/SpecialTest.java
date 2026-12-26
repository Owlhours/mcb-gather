package mcb.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SpecialTest {
    /** Netherrack came home, quartz did not: the build stops at once, not after it has made obsidian for a portal (seen). */
    @Test void aSecondTripForNothing() {
        List<Step> again = List.of(new Step.Obsidian(10), new Step.Trip(Map.of("quartz", 8), Map.of(), true));
        assertEquals(again.get(1), Special.inVain(again, Map.of("netherrack", 2, "quartz", 8)));
        assertNull(Special.inVain(again, Map.of("quartz", 16)), "half of it came: once more");
        assertNull(Special.inVain(again, null), "the first trip");
        assertNull(Special.inVain(List.of(new Step.Obsidian(10)), Map.of("quartz", 8)));
    }

    @Test void whatIsSaidBeforeABuildSetsOut() {
        assertNull(Special.text(List.of()));
        assertEquals("On the way it will make 6 obsidian on a lava pool.", Special.text(List.of(new Step.Obsidian(4), new Step.Obsidian(2))));
        assertEquals("On the way it will make 4 obsidian on a lava pool, and go to the Nether for 16 quartz.",
            Special.text(List.of(new Step.Obsidian(4), new Step.Trip(Map.of("quartz", 16), Map.of(), true))));
    }
}
