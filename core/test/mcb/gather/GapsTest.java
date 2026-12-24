package mcb.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

/** How much of a goal can't be had, and that the plan for the rest is one that works. */
class GapsTest {
    private static Function<Map<String, Integer>, Plan> with(Map<String, Integer> have, Map<String, Integer> stored) {
        Planner p = PlannerTest.planner();
        return g -> p.plan(g, have, stored, Set.of(), Set.of("oak_log", "stone", "grass_block"));
    }

    private static Map<String, Integer> goal(Object... a) {
        Map<String, Integer> m = new LinkedHashMap<>();
        for (int i = 0; i < a.length; i += 2) m.put((String) a[i], (Integer) a[i + 1]);
        return m;
    }

    @Test void whatHasNoSourceIsTheGapAndTheRestStays() {
        var plan = with(Map.of(), Map.of());
        Map<String, Integer> g = goal("oak_planks", 10, "white_wool", 5, "dirt", 32);
        assertEquals(Set.of("white_wool"), plan.apply(g).cannot().keySet());
        Gaps.Fit f = Gaps.fit(g, plan, k -> true);
        assertEquals(goal("oak_planks", 10, "dirt", 32), f.goal());
        assertEquals(Map.of("white_wool", 5), f.gaps());
        assertTrue(f.why().get("white_wool").contains("needs mobs"), f.why().toString());
        assertTrue(plan.apply(f.goal()).cannot().isEmpty());
        assertFalse(plan.apply(f.goal()).steps().isEmpty());
        assertEquals(goal("oak_planks", 10, "white_wool", 5, "dirt", 32), g, "the goal given is left alone");
    }

    /** Some of it is carried, some in a chest, some can be made of what is there: only the rest is the gap. */
    @Test void asManyAsCanBeHadStayInTheGoal() {
        Gaps.Fit f = Gaps.fit(goal("white_wool", 20), with(Map.of("white_wool", 3), Map.of("white_wool", 4, "string", 9)), k -> true);
        assertEquals(Map.of("white_wool", 9), f.goal());   // (3 + 4, and 2 of 9 string)
        assertEquals(Map.of("white_wool", 11), f.gaps());
    }

    /** Two items share the last of a material: the first in the goal keeps it, and nothing is counted twice. */
    @Test void twoItemsOfTheSameLastMaterial() {
        var plan = with(Map.of("diamond", 12, "stick", 8), Map.of());
        Map<String, Integer> g = goal("diamond_block", 1, "diamond_pickaxe", 2, "oak_planks", 4);
        Gaps.Fit f = Gaps.fit(g, plan, k -> true);
        assertTrue(plan.apply(f.goal()).cannot().isEmpty(), f.toString());
        for (var e : g.entrySet()) assertEquals(e.getValue(), f.goal().getOrDefault(e.getKey(), 0) + f.gaps().getOrDefault(e.getKey(), 0), e.getKey());
        assertEquals(4, f.goal().get("oak_planks"));
    }

    @Test void nothingMissingNothingLeftOut() {
        Map<String, Integer> g = goal("oak_door", 3, "dirt", 32);
        Gaps.Fit f = Gaps.fit(g, with(Map.of(), Map.of()), k -> true);
        assertEquals(g, f.goal());
        assertTrue(f.gaps().isEmpty() && f.why().isEmpty());
    }

    /** The temporary blocks are no part of the build: short of those there is no build without them. */
    @Test void whatTheBuildCannotDoWithoutStaysInTheGoal() {
        var plan = with(Map.of(), Map.of());
        Gaps.Fit f = Gaps.fit(goal("white_wool", 5, "string", 32), plan, k -> !k.equals("string"));
        assertEquals(goal("string", 32), f.goal());
        assertEquals(Set.of("string"), plan.apply(f.goal()).cannot().keySet());
    }
}
