package mcb.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Concrete is had by putting its powder into water and mining the block ({@link Concrete}; -Dmcbc.concrete=on). */
class ConcretePlanTest {
    static List<List<String>> n(int k, String o) {
        List<List<String>> out = new ArrayList<>();
        for (int i = 0; i < k; i++) out.add(List.of(o));
        return out;
    }

    @SafeVarargs static List<List<String>> cat(List<List<String>>... a) {
        List<List<String>> out = new ArrayList<>();
        for (var x : a) out.addAll(x);
        return out;
    }

    /** The game's recipes this needs, shaped like vanilla's. */
    static List<Recipe> game() {
        List<Recipe> r = new ArrayList<>();
        r.add(Recipe.craft("oak_planks", true, "oak_planks", 4, n(1, "oak_log")));
        r.add(Recipe.craft("stick", true, "stick", 4, n(2, "oak_planks")));
        r.add(Recipe.craft("crafting_table", true, "crafting_table", 1, n(4, "oak_planks")));
        r.add(Recipe.craft("wooden_pickaxe", false, "wooden_pickaxe", 1, cat(n(3, "oak_planks"), n(2, "stick"))));
        r.add(Recipe.craft("white_dye_bone", true, "white_dye", 3, n(1, "bone_meal")));
        r.add(Recipe.craft("white_dye", true, "white_dye", 1, n(1, "lily_of_the_valley")));
        r.add(Recipe.craft("red_dye", true, "red_dye", 1, n(1, "poppy")));
        r.add(Recipe.craft("black_dye", true, "black_dye", 1, n(1, "ink_sac")));
        for (String c : List.of("white", "red", "black"))
            r.add(Recipe.craft(c + "_concrete_powder", false, c + "_concrete_powder", 8, cat(n(4, "sand"), n(4, "gravel"), n(1, c + "_dye"))));
        return r;
    }

    static Planner planner(boolean on) {
        Map<String, List<String>> tools = new HashMap<>();
        return new Planner(Concrete.recipes(game(), on), Sources.sources(tools), Map.of("oak_planks", 300));
    }

    static Map<String, Integer> m(Object... kv) {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) out.put((String) kv[i], (Integer) kv[i + 1]);
        return out;
    }

    static int gathered(Plan p, String item) {
        return p.steps().stream().filter(s -> s instanceof Step.Gather g && g.item().equals(item)).mapToInt(s -> ((Step.Gather) s).count()).sum();
    }

    static int hardened(Plan p, String item) {
        return p.steps().stream().filter(s -> s instanceof Step.Harden h && h.recipe().output().equals(item)).mapToInt(s -> ((Step.Harden) s).times()).sum();
    }

    static int crafted(Plan p, String item) {
        return p.steps().stream().filter(s -> s instanceof Step.Craft c && c.recipe().output().equals(item)).mapToInt(s -> ((Step.Craft) s).times()).sum();
    }

    @Test void fromNothing() {
        Plan p = planner(true).plan(m("white_concrete", 10), m(), Set.of(), null);
        assertTrue(p.cannot().isEmpty(), p.cannot().toString());
        assertEquals(8, gathered(p, "sand"), p.steps().toString());
        assertEquals(8, gathered(p, "gravel"), p.steps().toString());
        assertEquals(2, gathered(p, "lily_of_the_valley"), p.steps().toString());
        assertEquals(2, crafted(p, "white_concrete_powder"), p.steps().toString());
        assertEquals(10, hardened(p, "white_concrete"), p.steps().toString());
        String s = p.steps().toString();
        assertTrue(s.indexOf("craft wooden_pickaxe") >= 0 && s.indexOf("craft wooden_pickaxe") < s.indexOf("set 10 white_concrete"), s);
        assertEquals("set 10 white_concrete", p.steps().get(p.steps().size() - 1).toString());
    }

    @Test void aColourThatCannotBeHadIsReportedAndTheRestIsPlanned() {
        Plan p = planner(true).plan(m("black_concrete", 3, "white_concrete", 2), m(), Set.of(), null);
        assertEquals(Set.of("black_concrete"), p.cannot().keySet(), p.cannot().toString());
        assertTrue(p.cannot().get("black_concrete").contains("ink_sac"), p.cannot().toString());
        assertEquals(2, hardened(p, "white_concrete"), p.steps().toString());
        assertEquals(0, hardened(p, "black_concrete"), p.steps().toString());
    }

    @Test void carriedPowderGoesStraightToTheWater() {
        Plan p = planner(true).plan(m("black_concrete", 5), m("black_concrete_powder", 5, "wooden_pickaxe", 1), Set.of(), null);
        assertEquals("[set 5 black_concrete]", p.steps().toString());
        assertTrue(p.cannot().isEmpty(), p.cannot().toString());
    }

    @Test void manyBlocksWantASecondWoodenPickaxe() {
        Plan p = planner(true).plan(m("white_concrete", 64), m(), Set.of(), null);
        assertEquals(2, crafted(p, "wooden_pickaxe"), p.steps().toString());
    }

    @Test void offIsAsBefore() {
        List<Recipe> game = game();
        assertEquals(game(), Concrete.recipes(game, false));
        Plan p = planner(false).plan(m("white_concrete", 10, "oak_planks", 4), m(), Set.of(), null);
        assertEquals(Set.of("white_concrete"), p.cannot().keySet());
        assertEquals("not a block v1 gathers (no recipe either)", p.cannot().get("white_concrete"));
        assertFalse(p.steps().toString().contains("sand"), p.steps().toString());
        assertTrue(Concrete.ON, "on unless -Dmcbc.concrete=off");
    }

    @Test void aFlowerThatIsNotFoundTakesOnlyItsOwnColour() {
        Map<String, Integer> goal = m("white_concrete", 2, "red_concrete", 2, "oak_planks", 4);
        assertEquals(List.of("red_concrete"), Concrete.blamed(planner(true), goal, m(), "poppy"));
        assertEquals(List.of("white_concrete", "red_concrete"), Concrete.blamed(planner(true), goal, m(), "sand"));
        // the rest of the build needs logs too: not the concrete's fault
        assertEquals(List.of(), Concrete.blamed(planner(true), goal, m(), "oak_log"));
    }

    // ---- where the powder goes in

    /** A flat grass field with a water trench, one deep, at z = 0 from x = 0 to 5. */
    static final class Field implements Concrete.World {
        final Map<List<Integer>, String> set = new HashMap<>();
        int barredBelowX = -100;
        @Override public String block(int x, int y, int z) {
            String s = set.get(List.of(x, y, z));
            if (s != null) return s;
            if (y == 63 && z == 0 && x >= 0 && x <= 5) return "water";
            return y > 63 ? "air" : y == 63 ? "grass_block" : "dirt";
        }
        @Override public boolean source(int x, int y, int z) { return block(x, y, z).equals("water"); }
        @Override public boolean barred(int x, int y, int z) { return x < barredBelowX; }
        Field with(int x, int y, int z, String b) { set.put(List.of(x, y, z), b); return this; }
    }

    @Test void aTrenchCellWithWaterOnBothSidesWillDo() {
        Concrete.Spot s = Concrete.spot(new Field(), 2, 63, 0);
        assertTrue(s != null && s.standY() == 64 && s.standX() == 2 && Math.abs(s.standZ()) == 1, String.valueOf(s));
        // the end of the trench has one source beside it: the water would not come back
        assertEquals(null, Concrete.spot(new Field(), 0, 63, 0));
    }

    @Test void theBotStandsOnTheSideOfTheWaterItComesFrom() {
        assertEquals(-1, Concrete.spot(new Field(), 2, 63, 0, 2, -9).standZ());
        assertEquals(1, Concrete.spot(new Field(), 2, 63, 0, 2, 9).standZ());
    }

    @Test void noSpotInDeepWaterOrOnAPlayersBlockOrByTheBuild() {
        assertEquals(null, Concrete.spot(new Field().with(2, 62, 0, "water"), 2, 63, 0));
        assertEquals(null, Concrete.spot(new Field().with(2, 62, 0, "oak_planks"), 2, 63, 0));
        assertEquals(null, Concrete.spot(new Field().with(4, 63, 1, "farmland"), 2, 63, 0));
        assertEquals(null, Concrete.spot(new Field().with(3, 64, -1, "torch"), 2, 63, 0));
        Field f = new Field();
        f.barredBelowX = 10;
        assertEquals(null, Concrete.spot(f, 2, 63, 0));
    }
}
