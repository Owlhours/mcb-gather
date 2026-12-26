package mcb.gather.bulk;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ProofTest {
    private static final Map<String, Integer> LEFT = Map.of("cobblestone", 128);

    private static String doubt(String kindNow, boolean joined, Map<String, Integer> left, Map<String, Integer> found, int foreign, boolean watched) {
        return new Proof().doubt(new Ownership.Container("overworld@1,64,1", "chest", kindNow, joined, left, found, foreign, watched));
    }

    @Test void theSameBlockWithExactlyWhatWasLeftIsTheBots() {
        assertNull(doubt("chest", false, LEFT, LEFT, 0, false));
        assertNull(doubt("chest", false, Map.of(), Map.of(), 0, true));
    }

    @Test void inDoubtItIsNot() {
        assertNotNull(doubt("barrel", false, LEFT, LEFT, 0, true));
        assertNotNull(doubt(null, false, LEFT, LEFT, 0, true));
        assertNotNull(doubt("chest", true, LEFT, LEFT, 0, true));
        assertNotNull(doubt("chest", false, LEFT, LEFT, 1, true));
        assertNotNull(doubt("chest", false, LEFT, Map.of("cobblestone", 127), 0, true));
        assertNotNull(doubt("chest", false, LEFT, Map.of("cobblestone", 128, "diamond", 1), 0, true));
        assertNotNull(doubt("chest", false, Map.of(), Map.of(), 0, false), "an empty one is no proof after a break");
    }
}
