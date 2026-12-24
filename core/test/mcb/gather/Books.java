package mcb.gather;

import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/** The recipes of the planner's tests for the tests in other packages: a few always, the game's own when they are there. */
public record Books(List<Recipe> recipes, Map<String, Source> sources, Map<String, Integer> fuel) {
    public Planner planner() { return new Planner(recipes, sources, fuel); }

    /** What can be got, in a fixed order. */
    public List<String> can() {
        Planner p = planner();
        p.plan(Map.of("dirt", 1), Map.of(), java.util.Set.of(), null);
        return new TreeSet<>(recipes.stream().map(Recipe::output).toList()).stream().filter(o -> p.cost(o) < Planner.INF).toList();
    }

    /** {@link PlannerReviewTest}'s recipes, and glass, coal and iron. */
    public static Books few() {
        List<Recipe> r = PlannerReviewTest.recipes();
        r.add(Recipe.smelt("glass", "glass", List.of("sand", "red_sand"), 200));
        r.add(Recipe.smelt("iron_ingot", "iron_ingot", List.of("raw_iron"), 200));
        r.add(Recipe.smelt("charcoal", "charcoal", List.of("oak_log", "birch_log"), 200));
        r.add(Recipe.craft("torch_coal", true, "torch", 4, List.of(List.of("coal"), List.of("stick"))));
        r.add(Recipe.craft("torch_charcoal", true, "torch", 4, List.of(List.of("charcoal"), List.of("stick"))));
        List<String> any = PlannerReviewTest.PICKAXES, stone = any.subList(1, any.size());
        Map<String, List<String>> tools = new java.util.HashMap<>();
        for (String b : List.of("stone", "deepslate", "granite", "diorite", "andesite", "tuff", "sandstone", "red_sandstone", "coal_ore", "deepslate_coal_ore")) tools.put(b, any);
        for (String b : List.of("iron_ore", "deepslate_iron_ore", "copper_ore", "deepslate_copper_ore")) tools.put(b, stone);
        return new Books(r, Sources.sources(tools), PlannerReviewTest.FUEL);
    }

    /** The game's own recipes ({@link VanillaBook}); null without MCB_VANILLA_DATA. */
    public static Books game() {
        VanillaBook b = VanillaBook.load();
        return b == null ? null : new Books(b.recipes, Sources.sources(b.tools), b.fuel);
    }
}
