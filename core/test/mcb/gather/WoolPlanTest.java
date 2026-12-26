package mcb.gather;

import static mcb.gather.PlannerTest.cat;
import static mcb.gather.PlannerTest.m;
import static mcb.gather.PlannerTest.n;
import static mcb.gather.PlannerTest.simulate;
import static mcb.gather.PlannerTest.strs;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** White wool from sheep ({@link Step.Hunt}) and the colours dyed from it. */
class WoolPlanTest {
    static final List<String> PLANKS = List.of("oak_planks", "birch_planks");
    static final List<String> PICKAXES = List.of("wooden_pickaxe", "stone_pickaxe", "iron_pickaxe");
    static final List<String> COLOURS = List.of("white", "orange", "magenta", "light_blue", "yellow", "lime", "pink", "gray",
        "light_gray", "cyan", "purple", "blue", "brown", "green", "red", "black");

    static Planner planner(List<Recipe> more, Map<String, Integer> fuel) {
        List<Recipe> r = new ArrayList<>(more);
        r.add(Recipe.craft("oak_planks", true, "oak_planks", 4, n(1, List.of("oak_log"))));
        r.add(Recipe.craft("birch_planks", true, "birch_planks", 4, n(1, List.of("birch_log"))));
        r.add(Recipe.craft("stick", true, "stick", 4, n(2, PLANKS)));
        r.add(Recipe.craft("crafting_table", true, "crafting_table", 1, n(4, PLANKS)));
        r.add(Recipe.craft("wooden_pickaxe", false, "wooden_pickaxe", 1, cat(n(3, PLANKS), n(2, List.of("stick")))));
        r.add(Recipe.craft("stone_pickaxe", false, "stone_pickaxe", 1, cat(n(3, List.of("cobblestone")), n(2, List.of("stick")))));
        r.add(Recipe.craft("furnace", false, "furnace", 1, n(8, List.of("cobblestone"))));
        r.add(Recipe.craft("shears", true, "shears", 1, n(2, List.of("iron_ingot"))));
        r.add(Recipe.smelt("iron_ingot", "iron_ingot", List.of("raw_iron"), 200));
        r.add(Recipe.craft("white_wool_from_string", true, "white_wool", 1, n(4, List.of("string"))));
        r.add(Recipe.craft("white_carpet", true, "white_carpet", 3, n(2, List.of("white_wool"))));
        r.add(Recipe.craft("white_bed", false, "white_bed", 1, cat(n(3, List.of("white_wool")), n(3, PLANKS))));
        // the dyeing recipes as the game has them: the dye and a wool of any other colour
        for (String c : List.of("white", "red", "black")) {
            List<String> others = COLOURS.stream().filter(o -> !o.equals(c)).map(o -> o + "_wool").toList();
            r.add(Recipe.craft("dye_" + c + "_wool", true, c + "_wool", 1, List.of(List.of(c + "_dye"), others)));
        }
        r.add(Recipe.craft("red_dye", true, "red_dye", 1, n(1, List.of("poppy"))));
        r.add(Recipe.craft("white_dye", true, "white_dye", 1, n(1, List.of("lily_of_the_valley"))));
        r.add(Recipe.craft("black_dye", true, "black_dye", 1, n(1, List.of("ink_sac"))));
        Map<String, List<String>> tools = new HashMap<>();
        tools.put("stone", PICKAXES);
        tools.put("iron_ore", List.of("stone_pickaxe", "iron_pickaxe"));
        Map<String, Integer> f = new LinkedHashMap<>();
        f.put("coal", 1600); f.put("oak_planks", 300); f.put("oak_log", 300); f.put("stick", 100);
        f.putAll(fuel);
        return new Planner(r, Sources.sources(tools), f);
    }

    static Planner planner() { return planner(List.of(), Map.of()); }

    @Test void woolMakesShearsFirst() {
        Planner p = planner();
        Plan plan = p.plan(m("white_wool", 12), m(), Set.of(), null);
        assertTrue(plan.cannot().isEmpty(), plan.cannot().toString());
        List<String> s = strs(plan);
        assertEquals("shear 12 white_wool", s.get(s.size() - 1), s.toString());
        int shears = s.indexOf("craft shears x1 (1)");
        assertTrue(shears >= 0 && s.contains("gather 2 raw_iron") && s.stream().anyMatch(x -> x.startsWith("craft stone_pickaxe"))
                && s.stream().anyMatch(x -> x.startsWith("craft furnace")), s.toString());
    }

    @Test void mobsAreNotBlocksWhatIsSeenSaysNothingAboutThem() {
        Planner p = planner();
        double blind = p.cost("white_wool");
        Set<String> everyBlock = new HashSet<>();
        p.sources().values().forEach(x -> everyBlock.addAll(x.blocks()));
        assertEquals(List.of("shear 1 white_wool"), strs(p.plan(m("white_wool", 1), m("shears", 1), Set.of(), everyBlock)));
        assertEquals(blind, p.cost("white_wool"), 1e-9);   // (a block not seen near counts 4 times: wool is no block and must not)
    }

    @Test void woolWithShearsIsShornForTheMissingCount() {
        assertEquals(List.of("shear 9 white_wool"), strs(planner().plan(m("white_wool", 12), m("shears", 1, "white_wool", 3), Set.of(), null)));
        assertEquals(List.of("take 2 white_wool", "take 1 shears", "shear 7 white_wool"),
                strs(planner().plan(m("white_wool", 12), m("white_wool", 3), m("white_wool", 2, "shears", 1), Set.of(), null)));
    }

    @Test void carpetAndBedPlanFromSheep() {
        // 6 carpets = 4 wool, a bed = 3: one shear step for both
        Plan plan = planner().plan(m("white_carpet", 6, "white_bed", 1), m("shears", 1), Set.of(), null);
        assertTrue(plan.cannot().isEmpty(), plan.cannot().toString());
        assertEquals(List.of("shear 7 white_wool"), strs(plan).stream().filter(x -> x.startsWith("shear")).toList(), strs(plan).toString());
    }

    @Test void colouredWoolIsWhiteWoolAndDye() {
        Plan plan = planner().plan(m("red_wool", 4), m("shears", 1), Set.of(), null);
        assertTrue(plan.cannot().isEmpty(), plan.cannot().toString());
        List<String> s = strs(plan);
        assertTrue(s.contains("shear 4 white_wool") && s.contains("gather 4 poppy"), s.toString());
        assertEquals("craft red_wool x4 (4)", s.get(s.size() - 1), s.toString());
        assertEquals(Map.of("red_dye", 4, "white_wool", 4), ((Step.Craft) plan.steps().get(s.size() - 1)).uses());
    }

    @Test void whiteAndRedShareTheShearing() {
        Plan plan = planner().plan(m("white_wool", 6, "red_wool", 6), m("shears", 1), Set.of(), null);
        assertTrue(plan.cannot().isEmpty(), plan.cannot().toString());
        assertEquals(List.of("shear 12 white_wool"), strs(plan).stream().filter(x -> x.startsWith("shear")).toList(), strs(plan).toString());
    }

    @Test void blackWoolNeedsInk() {
        Plan plan = planner().plan(m("black_wool", 2), m("shears", 1), Set.of(), null);
        assertTrue(String.valueOf(plan.cannot().get("black_wool")).contains("ink_sac"), plan.cannot().toString());
    }

    /** (a guard: the fuel rule of the block census already keeps these out of the furnace) */
    @Test void carriedWoolAndBannersAreNotFuel() {
        List<Recipe> more = List.of(Recipe.smelt("glass", "glass", List.of("sand"), 200),
            Recipe.craft("white_banner", false, "white_banner", 1, cat(n(6, List.of("white_wool")), n(1, List.of("stick")))));
        Planner p = planner(more, Map.of("white_wool", 100, "white_banner", 300));
        for (String f : List.of("white_wool", "white_banner")) {
            Plan plan = p.plan(m("glass", 1), m("sand", 1, f, 8, "shears", 1), Set.of(Planner.FURNACE), null);
            Step.Smelt smelt = (Step.Smelt) plan.steps().get(plan.steps().size() - 1);
            assertTrue(smelt.fuel().startsWith("oak_"), strs(plan).toString());
        }
    }

    @Test void woolWithoutAWayToShearsSaysSo() {
        Planner p = new Planner(List.of(Recipe.craft("white_wool", true, "white_wool", 1, n(4, List.of("string")))),
            Sources.sources(new HashMap<>()), Map.of());
        Plan plan = p.plan(m("white_wool", 2), m(), Set.of(), null);
        assertTrue(String.valueOf(plan.cannot().get("white_wool")).contains("shears"), plan.cannot().toString());
    }

    /** Every colour whose dye the sources reach, with the game's own recipes (skipped without MCB_VANILLA_DATA). */
    @Test void everyDyableColourPlansWithTheGamesRecipes() {
        VanillaBook b = VanillaBook.load();
        assumeTrue(b != null, "MCB_VANILLA_DATA does not name the game's data folder");
        Planner p = b.planner();
        for (String c : COLOURS) {
            String wool = c + "_wool";
            Plan plan = p.plan(m(wool, 3), m(), Set.of(), Set.of());
            if (c.equals("black")) { assertFalse(plan.cannot().isEmpty(), "black dye is ink or a wither rose"); continue; }
            assertTrue(plan.cannot().isEmpty(), wool + " " + plan.cannot());
            assertTrue(strs(plan).contains("shear 3 white_wool"), wool + " " + strs(plan));
            simulate(p, m(wool, 3), new HashMap<>(), Set.of());
        }
        Map<String, Integer> all = m("white_wool", 4, "red_wool", 4, "yellow_wool", 4, "lime_wool", 4, "white_bed", 1, "red_carpet", 3);
        Plan plan = p.plan(all, m(), Set.of(), Set.of());
        assertTrue(plan.cannot().isEmpty(), plan.cannot().toString());
        simulate(p, all, new HashMap<>(), Set.of());
    }

    @Test void woolIsOffUnlessSwitchedOn() {
        for (String v : new String[] {null, "off", "true"}) {
            var s = Sources.sources(Map.of());
            Sources.mobSwitch(s, v);
            assertFalse(s.containsKey("white_wool"), "" + v);
        }
        var s = Sources.sources(Map.of());
        Sources.mobSwitch(s, "on");
        assertTrue(s.containsKey("white_wool"));
    }

    @Test void aHuntGivenUpLeavesTheRestToGather() {
        Planner p = planner(List.of(), Map.of("oak_planks", 300)).without("white_wool", "no sheep found");
        Plan plan = p.plan(m("white_wool", 12, "dirt", 32), m(), Set.of(), Set.of());
        assertEquals("no sheep found", plan.cannot().get("white_wool"));
        assertEquals(List.of("gather 32 dirt"), strs(plan));
    }
}
