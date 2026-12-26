package mcb.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Stripped logs and wood: planned as "put the plain block down, strip it with an axe, take it back". */
class StripPlanTest {
    static final List<String> LOGS = List.of("oak_log", "oak_wood", "stripped_oak_log", "stripped_oak_wood");
    static final List<String> PLANKS = List.of("oak_planks");

    static List<List<String>> n(int k, List<String> opts) {
        List<List<String>> out = new ArrayList<>();
        for (int i = 0; i < k; i++) out.add(opts);
        return out;
    }

    static Planner planner(boolean strip) {
        List<Recipe> r = new ArrayList<>();
        r.add(Recipe.craft("oak_planks", true, "oak_planks", 4, n(1, LOGS)));
        r.add(Recipe.craft("stick", true, "stick", 4, n(2, PLANKS)));
        r.add(Recipe.craft("crafting_table", true, "crafting_table", 1, n(4, PLANKS)));
        List<List<String>> axe = n(3, PLANKS);
        axe.addAll(n(2, List.of("stick")));
        r.add(Recipe.craft("wooden_axe", false, "wooden_axe", 1, axe));
        r.add(Recipe.craft("oak_wood", true, "oak_wood", 3, n(4, List.of("oak_log"))));
        r.add(Recipe.craft("stripped_oak_wood", true, "stripped_oak_wood", 3, n(4, List.of("stripped_oak_log"))));
        r.add(Recipe.craft("bamboo_block", false, "bamboo_block", 1, n(9, List.of("bamboo"))));
        r.add(Recipe.smelt("charcoal", "charcoal", LOGS, 200));
        r.add(Recipe.smelt("glass", "glass", List.of("sand"), 200));
        r.add(Recipe.craft("furnace", false, "furnace", 1, n(8, List.of("cobblestone"))));
        if (strip) r.addAll(Stripping.recipes());
        Map<String, Integer> fuel = new LinkedHashMap<>();
        for (String f : List.of("oak_log", "oak_wood", "stripped_oak_log", "stripped_oak_wood")) fuel.put(f, 300);
        fuel.put("oak_planks", 300);
        fuel.put("stick", 100);
        fuel.put("wooden_axe", 200);
        return new Planner(r, Sources.sources(Map.of()), fuel);
    }

    static Plan plan(Map<String, Integer> goal, Map<String, Integer> have) {
        return planner(true).plan(goal, have, Set.of(), null);
    }

    static List<String> texts(Plan p) { return p.steps().stream().map(Object::toString).toList(); }

    static int gathered(Plan p, String item) {
        return p.steps().stream().filter(s -> s instanceof Step.Gather g && g.item().equals(item)).mapToInt(s -> ((Step.Gather) s).count()).sum();
    }

    @Test void logsAndAnAxeCarriedOnlyStrip() {
        Plan p = plan(Map.of("stripped_oak_log", 6), Map.of("oak_log", 6, "wooden_axe", 1));
        assertEquals(Map.of(), p.cannot());
        assertEquals(List.of("strip 6 oak_log"), texts(p));
    }

    @Test void theAxeIsMadeAndTheLogsForItGatheredOnTop() {
        Plan p = plan(Map.of("stripped_oak_log", 5), Map.of());
        assertEquals(Map.of(), p.cannot());
        List<String> t = texts(p);
        assertEquals("strip 5 oak_log", t.get(t.size() - 1), t.toString());
        assertTrue(t.stream().anyMatch(s -> s.startsWith("craft wooden_axe")), t.toString());
        assertTrue(gathered(p, "oak_log") >= 5 + 3, t.toString());   // 5 to strip; 3 + planks for table, sticks, axe
    }

    @Test void strippedWoodIsWoodThenStripped() {
        Plan p = plan(Map.of("stripped_oak_wood", 4), Map.of("oak_log", 8, "wooden_axe", 1));
        assertEquals(Map.of(), p.cannot());
        assertEquals(List.of("craft oak_wood x2 (6)", "strip 4 oak_wood"), texts(p));
    }

    @Test void strippedBambooBlock() {
        Plan p = plan(Map.of("stripped_bamboo_block", 1), Map.of("bamboo_block", 1, "wooden_axe", 1));
        assertEquals(List.of("strip 1 bamboo_block"), texts(p));
    }

    @Test void carriedStrippedLogsAreNotSawnOrBurntAheadOfTheBuild() {
        Plan p = plan(Map.of("stripped_oak_log", 4, "oak_planks", 4, "glass", 2), Map.of("stripped_oak_log", 4, "oak_log", 1, "cobblestone", 8, "sand", 2));
        for (Step s : p.steps()) {
            if (s instanceof Step.Craft c) assertEquals(0, c.uses().getOrDefault("stripped_oak_log", 0), texts(p).toString());
            if (s instanceof Step.Smelt m) assertTrue(!m.fuel().startsWith("stripped_"), texts(p).toString());
        }
    }

    @Test void strippedLogsAreNeverFuelHoweverManyAreCarried() {
        Plan p = plan(Map.of("glass", 2), Map.of("stripped_oak_log", 20, "cobblestone", 8, "sand", 2));
        for (Step s : p.steps()) if (s instanceof Step.Smelt m) assertTrue(!m.fuel().startsWith("stripped_"), texts(p).toString());
    }

    @Test void switchedOffTheyCannotBeHadAsBefore() {
        Plan p = planner(false).plan(Map.of("stripped_oak_log", 3), Map.of("oak_log", 3, "wooden_axe", 1), Set.of(), null);
        assertTrue(p.cannot().containsKey("stripped_oak_log"), p.toString());
        assertEquals(List.of(), p.steps());
    }

    @Test void aGoalWithoutStrippedBlocksPlansTheSame() {
        Map<String, Integer> goal = Map.of("oak_planks", 12, "oak_wood", 3, "glass", 3);
        Plan with = planner(true).plan(goal, Map.of(), Set.of(), null), without = planner(false).plan(goal, Map.of(), Set.of(), null);
        assertEquals(texts(without), texts(with));
    }
}
