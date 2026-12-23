package mcb.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** (MCB_TOOLWORK) What a build with farmland and dirt paths asks for can be gathered from nothing, with the game's own recipes ({@link VanillaBook}; skipped without them). */
class FarmPlanTest {
    @Test void toolsSeedsAndDirtAreHadFromNothing() {
        VanillaBook b = VanillaBook.load();
        assumeTrue(b != null, "MCB_VANILLA_DATA");
        Map<String, Integer> goal = Map.of("dirt", 4, "wheat_seeds", 2, "stone_hoe", 2, "stone_shovel", 2, "oak_planks", 2, "cobblestone", 32);
        Plan p = b.planner().plan(goal, Map.of(), Set.of(), Set.of("oak_log", "grass_block", "short_grass", "stone"));
        assertTrue(p.cannot().isEmpty(), p.cannot().toString());
        assertTrue(p.steps().toString().contains("stone_hoe") && p.steps().toString().contains("wheat_seeds"), p.steps().toString());
    }
}
