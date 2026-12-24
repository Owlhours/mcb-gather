package mcb.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** The copper pickaxe gets iron and copper, but its own copper takes such a pickaxe first (the game's tags and recipes, cut short). */
class CopperPickaxeTest {
    static final List<String> ANY = List.of("wooden_pickaxe", "stone_pickaxe", "copper_pickaxe", "iron_pickaxe");
    static final List<String> COBBLE = List.of("cobblestone", "cobbled_deepslate");

    static Planner planner() {
        List<Recipe> r = new ArrayList<>();
        r.add(Recipe.craft("oak_planks", true, "oak_planks", 4, PlannerTest.n(1, List.of("oak_log"))));
        r.add(Recipe.craft("stick", true, "stick", 4, PlannerTest.n(2, List.of("oak_planks"))));
        r.add(Recipe.craft("crafting_table", true, "crafting_table", 1, PlannerTest.n(4, List.of("oak_planks"))));
        r.add(Recipe.craft("furnace", false, "furnace", 1, PlannerTest.n(8, COBBLE)));
        for (var e : Map.of("wooden", List.of("oak_planks"), "stone", COBBLE, "copper", List.of("copper_ingot"), "iron", List.of("iron_ingot")).entrySet())
            r.add(Recipe.craft(e.getKey() + "_pickaxe", false, e.getKey() + "_pickaxe", 1, PlannerTest.cat(PlannerTest.n(3, e.getValue()), PlannerTest.n(2, List.of("stick")))));
        r.add(Recipe.smelt("copper_ingot", "copper_ingot", List.of("raw_copper"), 200));
        r.add(Recipe.smelt("iron_ingot", "iron_ingot", List.of("raw_iron"), 200));
        Map<String, List<String>> tools = new LinkedHashMap<>();
        for (String b : List.of("stone", "deepslate")) tools.put(b, ANY);
        for (String b : List.of("iron_ore", "deepslate_iron_ore", "copper_ore", "deepslate_copper_ore")) tools.put(b, ANY.subList(1, 4));
        Map<String, Integer> fuel = new LinkedHashMap<>();
        fuel.put("oak_planks", 300);
        return new Planner(r, Sources.sources(tools), fuel);
    }

    static List<String> pickaxes(Plan p) {
        return p.steps().stream().filter(s -> s instanceof Step.Craft).map(s -> ((Step.Craft) s).recipe().output()).filter(o -> o.endsWith("_pickaxe")).toList();
    }

    /** "too deep at raw_copper": the copper pickaxe looked cheaper than the stone one, for the iron and for its own copper. */
    @Test void ironWithOnlyCopperOreInSightTakesAStonePickaxe() {
        for (Set<String> seen : List.of(Set.of("copper_ore"), Set.of("deepslate_copper_ore"), Set.of("copper_ore", "iron_ore"), Set.of("copper_ore", "oak_log")))
            for (String goal : List.of("iron_ingot", "copper_ingot", "raw_iron", "raw_copper")) {
                Plan p = planner().plan(PlannerTest.m(goal, 5), PlannerTest.m(), Set.of(), seen);
                assertEquals(List.of("wooden_pickaxe", "stone_pickaxe"), pickaxes(p), goal + " " + seen);
                assertTrue(PlannerTest.simulate(planner(), PlannerTest.m(goal, 5), PlannerTest.m(), seen) < 30, goal + " " + seen);
            }
    }

    @Test void copperThatIsThereStillMakesThePickaxe() {
        Set<String> seen = Set.of("copper_ore", "oak_log");
        for (var have : List.of(PlannerTest.m("copper_ingot", 3, "stick", 2), PlannerTest.m("copper_ingot", 3, "oak_log", 2), PlannerTest.m("copper_ingot", 3)))
            assertEquals(List.of("copper_pickaxe"), pickaxes(planner().plan(PlannerTest.m("raw_iron", 5), have, Set.of(Planner.TABLE), seen)), have.toString());
        assertEquals(List.of("copper_pickaxe"), pickaxes(planner().plan(PlannerTest.m("raw_iron", 5), PlannerTest.m("copper_ingot", 1), PlannerTest.m("copper_ingot", 2), Set.of(Planner.TABLE), seen)), "partly stored");
        assertEquals(List.of("wooden_pickaxe", "stone_pickaxe"), pickaxes(planner().plan(PlannerTest.m("raw_iron", 5), PlannerTest.m("copper_ingot", 2), Set.of(Planner.TABLE), seen)), "one too few");
    }

    @Test void rawCopperThatIsThereToo() {
        Plan p = planner().plan(PlannerTest.m("raw_iron", 5), PlannerTest.m("raw_copper", 3), Set.of(Planner.TABLE, Planner.FURNACE), Set.of("copper_ore", "oak_log"));
        assertEquals(List.of("copper_pickaxe"), pickaxes(p));
    }
}
