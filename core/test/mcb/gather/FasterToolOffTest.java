package mcb.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** A planner that was given no {@code DigSpeeds} (the client's switch is off) plans exactly as before there were any. */
class FasterToolOffTest {
    static final List<String> PLANKS = List.of("oak_planks", "birch_planks", "spruce_planks");
    /** Vanilla's #stone_tool_materials and #stone_crafting_materials, as far as they are found in the overworld. */
    static final List<String> COBBLE = List.of("cobblestone", "cobbled_deepslate");
    static final List<String> PICKAXES = List.of("wooden_pickaxe", "stone_pickaxe", "iron_pickaxe");

    /** A recipe book shaped like vanilla's, with the pickaxe, axe and shovel of wood, stone and iron. */
    static Planner planner() {
        List<Recipe> r = new ArrayList<>();
        for (String w : List.of("oak", "birch", "spruce")) r.add(Recipe.craft(w + "_planks", true, w + "_planks", 4, PlannerTest.n(1, List.of(w + "_log"))));
        r.add(Recipe.craft("stick", true, "stick", 4, PlannerTest.n(2, PLANKS)));
        r.add(Recipe.craft("crafting_table", true, "crafting_table", 1, PlannerTest.n(4, PLANKS)));
        for (var e : List.of(Map.entry("wooden", PLANKS), Map.entry("stone", COBBLE), Map.entry("iron", List.of("iron_ingot")))) {
            for (var t : List.of(Map.entry("_pickaxe", 3), Map.entry("_axe", 3), Map.entry("_shovel", 1)))
                r.add(Recipe.craft(e.getKey() + t.getKey(), false, e.getKey() + t.getKey(), 1, PlannerTest.cat(PlannerTest.n(t.getValue(), e.getValue()), PlannerTest.n(2, List.of("stick")))));
        }
        r.add(Recipe.craft("furnace", false, "furnace", 1, PlannerTest.n(8, COBBLE)));
        r.add(Recipe.craft("chest", false, "chest", 1, PlannerTest.n(8, PLANKS)));
        r.add(Recipe.craft("oak_fence", false, "oak_fence", 3, PlannerTest.cat(PlannerTest.n(4, List.of("oak_planks")), PlannerTest.n(2, List.of("stick")))));
        r.add(Recipe.craft("oak_door", false, "oak_door", 3, PlannerTest.n(6, List.of("oak_planks"))));
        r.add(Recipe.craft("stone_bricks", true, "stone_bricks", 4, PlannerTest.n(4, List.of("stone"))));
        r.add(Recipe.craft("white_wool", true, "white_wool", 1, PlannerTest.n(4, List.of("string"))));
        r.add(Recipe.smelt("stone", "stone", List.of("cobblestone"), 200));
        r.add(Recipe.smelt("glass", "glass", List.of("sand"), 200));
        r.add(Recipe.smelt("iron_ingot", "iron_ingot", List.of("raw_iron"), 200));
        r.add(Recipe.smelt("charcoal", "charcoal", List.of("oak_log", "birch_log", "spruce_log"), 200));
        Map<String, List<String>> tools = new HashMap<>();
        for (String b : List.of("stone", "deepslate", "coal_ore")) tools.put(b, PICKAXES);
        tools.put("iron_ore", List.of("stone_pickaxe", "iron_pickaxe"));
        Map<String, Integer> fuel = new LinkedHashMap<>();
        fuel.put("coal", 1600); fuel.put("charcoal", 1600);
        for (String w : List.of("oak", "birch", "spruce")) { fuel.put(w + "_planks", 300); fuel.put(w + "_log", 300); }
        fuel.put("stick", 100); fuel.put("wooden_pickaxe", 200); fuel.put("crafting_table", 300);
        return new Planner(r, Sources.sources(tools), fuel);
    }

    static final List<String> GOALS = List.of("cobblestone", "oak_log", "birch_log", "oak_planks", "spruce_planks", "dirt", "sand", "stone", "glass",
        "stone_bricks", "oak_fence", "oak_door", "iron_ingot", "white_wool", "chest", "crafting_table", "furnace", "cobbled_deepslate");
    static final List<String> HAVE = List.of("cobblestone", "oak_log", "birch_log", "oak_planks", "birch_planks", "stick", "dirt", "sand", "stone", "coal",
        "wooden_pickaxe", "stone_pickaxe", "iron_pickaxe", "wooden_axe", "stone_shovel", "crafting_table", "furnace", "iron_ingot");
    static final List<String> SEEN = List.of("oak_log", "birch_log", "spruce_log", "stone", "deepslate", "sand", "dirt", "grass_block", "iron_ore");

    static Map<String, Integer> some(Random r, List<String> of, int most, int each) {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (int k = r.nextInt(most + 1); k > 0; k--) out.put(of.get(r.nextInt(of.size())), 1 + r.nextInt(r.nextInt(4) == 0 ? each : 12));
        for (String t : List.copyOf(out.keySet())) if (t.endsWith("axe") || t.endsWith("shovel")) out.put(t, 1 + out.get(t) % 2);
        return out;
    }

    /** 3000 made-up goals, inventories, storages and surroundings; the digest was taken on 68520f26 (a473f206 has the same planner), before the planner knew any break speeds;
     *  renewed with the wool step, which changed one reason in 385 of them (white wool: "needs shears" in place of "needs string") and no plan. */
    @Test void plansAreTodaysPlans() throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        Planner p = planner();
        Random r = new Random(21);
        int steps = 0;
        for (int i = 0; i < 3000; i++) {
            Map<String, Integer> goal = some(r, GOALS, 5, 400);
            Map<String, Integer> have = some(r, HAVE, 6, 100), store = r.nextBoolean() ? Map.of() : some(r, HAVE, 6, 200);
            Set<String> near = r.nextInt(3) == 0 ? Set.of(Planner.TABLE) : Set.of();
            Set<String> seen = null;
            if (r.nextInt(3) > 0) { seen = new HashSet<>(); for (String s : SEEN) if (r.nextBoolean()) seen.add(s); }
            Plan plan = p.plan(goal, have, store, near, seen);
            steps += plan.steps().size();
            md.update((plan.steps() + "|" + plan.cannot() + "|" + plan.missing() + "|" + plan.take() + "\n").getBytes(StandardCharsets.UTF_8));
        }
        StringBuilder hex = new StringBuilder();
        for (byte b : md.digest()) hex.append(String.format("%02x", b));
        assertEquals("23148 7277060f35a258f13c57c836c233c3ec689d70c11e8770666738c9c31d3db9e9", steps + " " + hex);
    }
}
