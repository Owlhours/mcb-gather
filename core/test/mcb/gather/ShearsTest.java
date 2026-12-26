package mcb.gather;

import static mcb.gather.PlannerTest.cat;
import static mcb.gather.PlannerTest.m;
import static mcb.gather.PlannerTest.n;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Leaves blocks: had by breaking them with shears held, the shears made (two iron ingots) when none are carried or stored. */
class ShearsTest {
    static final List<String> LEAVES = List.of("oak_leaves", "birch_leaves", "spruce_leaves", "jungle_leaves", "acacia_leaves",
        "dark_oak_leaves", "mangrove_leaves", "cherry_leaves", "pale_oak_leaves", "azalea_leaves", "flowering_azalea_leaves");
    static final List<String> PICKAXES = List.of("wooden_pickaxe", "stone_pickaxe", "iron_pickaxe");

    @org.junit.jupiter.api.BeforeEach
    void on() { System.setProperty("mcbc.shears", "on"); }

    @org.junit.jupiter.api.AfterEach
    void off() { System.clearProperty("mcbc.shears"); }

    /** -Dmcbc.shears=off: as before leaves could be gathered (on is the default). */
    @Test
    void withTheSwitchOffLeavesCannotBeGotAndNothingElseChanges() {
        System.clearProperty("mcbc.shears");
        assertTrue(Sources.shearsOn());
        System.setProperty("mcbc.shears", "off");
        Planner p = planner();
        for (String leaves : LEAVES) assertFalse(p.sources().containsKey(leaves), leaves);
        Plan plan = p.plan(m("oak_leaves", 4), m("shears", 1), Set.of(), null);
        assertTrue(plan.steps().isEmpty(), plan.steps().toString());
        assertEquals(Map.of("oak_leaves", "not a block v1 gathers (no recipe either)"), plan.cannot());
        assertFalse(Sources.spoils(p.sources().get("oak_sapling"), "shears"));
    }

    static Planner planner() {
        List<String> planks = List.of("oak_planks");
        List<Recipe> r = new ArrayList<>();
        r.add(Recipe.craft("oak_planks", true, "oak_planks", 4, n(1, List.of("oak_log"))));
        r.add(Recipe.craft("stick", true, "stick", 4, n(2, planks)));
        r.add(Recipe.craft("crafting_table", true, "crafting_table", 1, n(4, planks)));
        r.add(Recipe.craft("wooden_pickaxe", false, "wooden_pickaxe", 1, cat(n(3, planks), n(2, List.of("stick")))));
        r.add(Recipe.craft("stone_pickaxe", false, "stone_pickaxe", 1, cat(n(3, List.of("cobblestone")), n(2, List.of("stick")))));
        r.add(Recipe.craft("furnace", false, "furnace", 1, n(8, List.of("cobblestone"))));
        r.add(Recipe.smelt("iron_ingot", "iron_ingot", List.of("raw_iron"), 200));
        r.add(Recipe.craft("shears", true, "shears", 1, n(2, List.of("iron_ingot"))));
        r.add(Recipe.smelt("leaf_litter", "leaf_litter", LEAVES, 200));
        Map<String, List<String>> tools = new HashMap<>();
        tools.put("stone", PICKAXES);
        tools.put("iron_ore", List.of("stone_pickaxe", "iron_pickaxe"));
        Map<String, Integer> fuel = new LinkedHashMap<>();
        fuel.put("oak_leaves", 1600);   // (were leaves a fuel, the best one there is)
        fuel.put("azalea_leaves", 1600);
        fuel.put("oak_planks", 300);
        fuel.put("oak_log", 300);
        fuel.put("stick", 100);
        return new Planner(r, Sources.sources(tools), fuel);
    }

    static Plan plan(Map<String, Integer> goal, Map<String, Integer> have) {
        return planner().plan(goal, have, Set.of(), null);
    }

    static List<String> gathered(Plan plan) {
        List<String> out = new ArrayList<>();
        for (Step s : plan.steps()) if (s instanceof Step.Gather g) out.add(g.item());
        return out;
    }

    static boolean crafts(Plan plan, String item) {
        return plan.steps().stream().anyMatch(s -> s instanceof Step.Craft c && c.recipe().output().equals(item));
    }

    @Test
    void everyLeavesBlockIsGatheredWithTheCarriedShears() {
        for (String leaves : LEAVES) {
            Plan p = plan(m(leaves, 10), m("shears", 1));
            assertTrue(p.cannot().isEmpty(), leaves + ": " + p.cannot());
            assertEquals(1, p.steps().size(), leaves + ": " + p.steps());
            Step.Gather g = assertInstanceOf(Step.Gather.class, p.first());
            assertEquals(leaves, g.item());
            assertEquals(10, g.count());
            assertEquals(List.of(leaves), g.source().blocks());
            assertEquals(List.of("shears"), g.source().tools());
        }
    }

    @Test
    void shearsAreMadeFromCarriedIronWhenNoneAreHad() {
        Plan p = plan(m("oak_leaves", 10), m("iron_ingot", 2));
        assertTrue(p.cannot().isEmpty(), p.cannot().toString());
        assertEquals(2, p.steps().size(), p.steps().toString());
        assertTrue(crafts(p, "shears"), p.steps().toString());
        assertEquals("oak_leaves", assertInstanceOf(Step.Gather.class, p.steps().get(1)).item());
    }

    @Test
    void fromNothingTheShearsAreMadeFirstAndTheLeavesAreNotBurnt() {
        Plan p = plan(m("azalea_leaves", 3, "birch_leaves", 300), m());
        assertTrue(p.cannot().isEmpty(), p.cannot().toString());
        assertEquals(1, p.steps().stream().filter(s -> s instanceof Step.Craft c && c.recipe().output().equals("shears")).count(), p.steps().toString());
        assertTrue(gathered(p).containsAll(List.of("raw_iron", "azalea_leaves", "birch_leaves")), p.steps().toString());
        int shears = -1, first = -1;
        for (int i = 0; i < p.steps().size(); i++) {
            if (p.steps().get(i) instanceof Step.Craft c && c.recipe().output().equals("shears")) shears = i;
            if (first < 0 && p.steps().get(i) instanceof Step.Gather g && g.item().endsWith("_leaves")) first = i;
            if (p.steps().get(i) instanceof Step.Smelt s) assertFalse(s.fuel().endsWith("_leaves"), s.toString());
        }
        assertTrue(shears >= 0 && shears < first, p.steps().toString());
    }

    @Test
    void storedShearsAreTaken() {
        Plan p = planner().plan(m("cherry_leaves", 4), m(), m("shears", 1), Set.of(), null);
        assertEquals(List.of("take 1 shears", "gather 4 cherry_leaves"), p.steps().stream().map(Object::toString).toList());
    }

    @Test
    void storedLeavesAreNotBurnt() {
        Plan p = planner().plan(m("iron_ingot", 3), m("raw_iron", 3, "furnace", 1), m("oak_leaves", 64, "azalea_leaves", 64), Set.of(), null);
        assertTrue(p.take().isEmpty(), p.take().toString());
        for (Step s : p.steps()) if (s instanceof Step.Smelt x) assertFalse(x.fuel().endsWith("_leaves"), x.toString());
    }

    @Test
    void saplingsAndApplesStillComeFromLeavesWithoutShears() {
        Plan p = plan(m("oak_sapling", 1, "apple", 1), m());
        assertEquals(List.of("oak_sapling", "apple"), gathered(p));
        assertFalse(crafts(p, "shears"), p.steps().toString());
        for (Step s : p.steps()) if (s instanceof Step.Gather g) assertTrue(g.source().tools().isEmpty(), g.toString());
    }

    @Test
    void leafLitterIsStillPickedUpNotSmeltedFromLeaves() {
        for (Set<String> seen : java.util.Arrays.asList(null, Set.of("oak_leaves"), Set.of("leaf_litter"))) {
            Plan p = planner().plan(m("leaf_litter", 8), m("shears", 1), Set.of(), seen);
            assertEquals(List.of("gather 8 leaf_litter"), p.steps().stream().map(Object::toString).toList(), "seen " + seen);
        }
    }

    @Test
    void leavesAreLookedForByTheirTrunks() {
        assertEquals("pale_oak_log", Sources.trunkOf("pale_oak_leaves"));
        assertEquals("mangrove_log", Sources.trunkOf("mangrove_leaves"));
        assertEquals(null, Sources.trunkOf("flowering_azalea_leaves"));   // (an oak trunk would lead to any oak)
        assertEquals(null, Sources.trunkOf("oak_log"));
    }

    @Test
    void theMinerMustNotHoldWhatLosesTheDrop() {
        Map<String, Source> src = planner().sources();
        for (String chance : List.of("oak_sapling", "cherry_sapling", "apple", "wheat_seeds"))
            assertTrue(Sources.spoils(src.get(chance), "shears"), chance);
        assertFalse(Sources.spoils(src.get("flint"), "shears"));
        for (String leaves : LEAVES) {
            assertFalse(Sources.spoils(src.get(leaves), "shears"), leaves);
            assertTrue(Sources.spoils(src.get(leaves), "diamond_hoe"), leaves);
        }
        assertFalse(Sources.spoils(src.get("oak_sapling"), "iron_hoe"));
        assertFalse(Sources.spoils(src.get("oak_log"), "shears"));
    }
}
