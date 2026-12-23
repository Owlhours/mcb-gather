package mcb.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Map;
import org.junit.jupiter.api.Test;

/** Which hoe or shovel goes on a gather goal ({@link WorkTools}). */
class WorkToolsTest {
    static Map.Entry<String, Integer> hoe(int cells, Map<String, Integer> left, Map<String, Integer> carried, String... stored) {
        return WorkTools.goal("_hoe", cells, left, carried, java.util.Set.of(stored)::contains);
    }

    @Test void stoneOnesWithASpare() {
        assertEquals(Map.entry("stone_hoe", 2), hoe(4, Map.of(), Map.of()));
        assertEquals(Map.entry("stone_hoe", 2), hoe(104, Map.of(), Map.of()));   // 130 uses
        assertEquals(Map.entry("stone_hoe", 3), hoe(105, Map.of(), Map.of()));
        assertEquals("stone_shovel", WorkTools.goal("_shovel", 1, Map.of(), Map.of(), x -> false).getKey());
    }

    @Test void oneCarriedThatWillDoIsKept() {
        assertEquals(Map.entry("iron_hoe", 1), hoe(74, Map.of("iron_hoe", 250), Map.of("iron_hoe", 1)));
        assertEquals(Map.entry("wooden_hoe", 2), hoe(20, Map.of("wooden_hoe", 114), Map.of("wooden_hoe", 2)));
    }

    @Test void aWornOneIsNotEnough() {
        assertEquals(Map.entry("stone_hoe", 2), hoe(76, Map.of("iron_hoe", 250), Map.of("iron_hoe", 1)));   // (2 x 95 + 64 uses)
        assertEquals(Map.entry("stone_hoe", 4), hoe(100, Map.of("stone_hoe", 10), Map.of("stone_hoe", 2)));   // two new ones beside the two worn out
    }

    @Test void aGoodOneInStorageIsFetched() {
        assertEquals(Map.entry("diamond_hoe", 1), hoe(20, Map.of(), Map.of(), "diamond_hoe", "iron_hoe"));
        assertEquals(Map.entry("iron_hoe", 2), hoe(20, Map.of("iron_hoe", 3), Map.of("iron_hoe", 1), "iron_hoe"));   // (the one carried is worn out)
        assertEquals(Map.entry("stone_hoe", 2), hoe(20, Map.of(), Map.of(), "wooden_hoe"));
    }
}
