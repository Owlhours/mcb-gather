package mcb.gather;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

/**
 * Random goals, inventories and stores, played by {@link GatherSim}: every plan ends with the goal carried and no step uses what is not there.
 * On a few recipes always; on all of the game's own when MCB_VANILLA_DATA names its data folder ({@link VanillaBook}). MCB_PROP_RUNS: how many
 * cases each (default 200). A case is its seed: the message of a failure is enough to play it again.
 */
class PlannerPropertyTest {
    static final int RUNS = Integer.parseInt(System.getenv().getOrDefault("MCB_PROP_RUNS", "200"));

    /** A planner, its fuels, its recipes' outputs, what of them can be got, and what a player may carry. */
    record Book(Planner p, Map<String, Integer> fuel, List<Recipe> recipes, List<String> can, List<String> stuff) {
        static Book of(Planner p, Map<String, Integer> fuel, List<Recipe> recipes) {
            Set<String> out = new TreeSet<>(), stuff = new TreeSet<>(p.sources().keySet());
            for (Recipe r : recipes) {
                out.add(r.output());
                for (List<String> s : r.slots()) stuff.addAll(s);
            }
            List<String> can = out.stream().filter(o -> p.cost(o) < Planner.INF).toList();
            stuff.addAll(can);
            return new Book(p, fuel, recipes, can, List.copyOf(stuff));
        }
    }

    static Book few() { return Book.of(PlannerReviewTest.planner(), PlannerReviewTest.FUEL, PlannerReviewTest.recipes()); }

    static Book game() {
        VanillaBook b = VanillaBook.load();
        assumeTrue(b != null, "MCB_VANILLA_DATA does not name the game's data folder");
        return Book.of(b.planner(), b.fuel, b.recipes);
    }

    static Map<String, Integer> some(Random r, List<String> pool, int kinds, int max) {
        Map<String, Integer> g = new LinkedHashMap<>();
        for (int i = 1 + r.nextInt(kinds); i > 0; i--) g.put(pool.get(r.nextInt(pool.size())), 1 + r.nextInt(max));
        return g;
    }

    static void each(Book b, int runs, boolean stocked, Consumer<GatherSim> play) {
        List<String> bad = new ArrayList<>();
        for (int seed = 0; seed < runs; seed++) {
            Random r = new Random(seed);
            GatherSim s = new GatherSim(b.p, b.fuel, some(r, b.can, 5, 40), stocked ? some(r, b.stuff, 8, 20) : Map.of(), stocked ? some(r, b.stuff, 8, 40) : Map.of());
            if (r.nextInt(3) == 0) s.near.add(Planner.TABLE);
            if (r.nextInt(3) == 0) s.near.add(Planner.FURNACE);
            s.rnd = r;
            String start = "seed " + seed + ": goal " + s.goal + ", carried " + s.inv + ", stored " + s.store + ", near " + s.near;
            try { play.accept(s); } catch (GatherSim.Broken e) { bad.add(start + "\n    " + e.getMessage()); }
        }
        assertTrue(bad.isEmpty(), () -> bad.size() + " of " + runs + " goals not reached, the first: " + String.join("\n  ", bad.subList(0, Math.min(4, bad.size()))));
    }

    /** One plan's steps in order. */
    static void whole(Book b) {
        for (boolean stocked : new boolean[] {false, true}) each(b, RUNS, stocked, s -> { s.rnd = null; s.whole(null); });
    }

    /** The first step, then a new plan, as the client does; "any wood" brings some kind, and things carried get lost. */
    static void rounds(Book b) {
        for (boolean stocked : new boolean[] {false, true}) each(b, RUNS, stocked, s -> {
            // a forest of all kinds, or of one or two
            List<String> logs = b.p.sources().keySet().stream().filter(x -> x.endsWith("_log")).toList();
            if (s.rnd.nextInt(3) > 0) s.woods = Set.copyOf(List.of(logs.get(s.rnd.nextInt(logs.size())), logs.get(s.rnd.nextInt(logs.size()))).stream().distinct().toList());
            s.loses = true;
            s.rounds(s.woods == null || s.rnd.nextBoolean() ? null : near(b, s.woods), 400);
        });
    }

    /** Small things of wood, a few logs of any kind carried, in a forest of one or two kinds. */
    static void wood(Book b) {
        List<String> logs = b.p.sources().keySet().stream().filter(x -> x.endsWith("_log")).toList();
        List<String> things = b.can.stream().filter(o -> b.recipes.stream().anyMatch(r -> r.output().equals(o) && r.slots().stream().anyMatch(s -> s.stream().anyMatch(x -> x.endsWith("_planks") || x.endsWith("_slab"))))).toList();
        List<String> bad = new ArrayList<>();
        for (int seed = 0; seed < 3 * RUNS; seed++) {
            Random r = new Random(seed);
            GatherSim s = new GatherSim(b.p, b.fuel, some(r, things, 2, 8), some(r, logs, 2, 3), Map.of());
            s.near.addAll(Set.of(Planner.TABLE, Planner.FURNACE));
            s.woods = Set.copyOf(new TreeSet<>(some(r, logs, 2, 1).keySet()));
            s.rnd = r;
            String start = "seed " + seed + ": goal " + s.goal + ", carried " + s.inv + ", forest " + s.woods;
            try { s.rounds(near(b, s.woods), 200); } catch (GatherSim.Broken e) { bad.add(start + "\n    " + e.getMessage()); }
        }
        assertTrue(bad.isEmpty(), () -> bad.size() + " of " + 3 * RUNS + " goals not reached, the first: " + String.join("\n  ", bad.subList(0, Math.min(4, bad.size()))));
    }

    /** The natural blocks but for the woods that do not grow here. */
    static Set<String> near(Book b, Set<String> woods) {
        Set<String> seen = new TreeSet<>();
        b.p.sources().values().forEach(x -> { if (!x.item().endsWith("_log") || woods.contains(x.item())) seen.addAll(x.blocks()); });
        return seen;
    }

    /** An item taken apart by its recipes (one kind for "any of these", the same everywhere) can be made of the parts: never "can't". */
    static void parts(Book b, int items) {
        List<String> bad = new ArrayList<>();
        Map<String, List<Recipe>> by = new HashMap<>();
        for (Recipe r : b.recipes) by.computeIfAbsent(r.output(), k -> new ArrayList<>()).add(r);
        List<String> outs = List.copyOf(new TreeSet<>(by.keySet()));
        for (int seed = 0; seed < 5 * RUNS; seed++) {
            Random r = new Random(seed);
            Map<String, Integer> rank = new HashMap<>(), goal = new LinkedHashMap<>(), all = new TreeMap<>();
            for (String i : b.stuff) rank.put(i, r.nextInt());
            while (goal.size() < items) {
                String t = outs.get(r.nextInt(outs.size()));
                if (goal.putIfAbsent(t, 1 + r.nextInt(8)) == null) apart(by, rank, r, t, goal.get(t)).forEach((k, v) -> all.merge(k, v, Integer::sum));
            }
            all.merge("coal", 64, Integer::sum);
            // (what is a goal itself is not there as a part of another)
            if (goal.keySet().stream().anyMatch(all::containsKey)) continue;
            Plan p = b.p.plan(goal, all, Set.of(Planner.TABLE, Planner.FURNACE), Set.of());
            if (!p.cannot().isEmpty()) bad.add("seed " + seed + ": " + goal + " of " + all + ": " + p.cannot());
        }
        // (two items may both do with several ways to use the same parts, wax on the block or on the slabs: they are planned one after the other,
        // and the first may take what only the second needs. 9 of 5000 when this was written)
        assertTrue(bad.size() <= (items == 1 ? 0 : 5 * RUNS / 100), () -> bad.size() + " of " + 5 * RUNS + " not made of their parts, the first: " + String.join("\n  ", bad.subList(0, Math.min(4, bad.size()))));
    }

    /** What n of the item are made of, one to three recipes down. */
    static Map<String, Integer> apart(Map<String, List<Recipe>> by, Map<String, Integer> rank, Random r, String item, int n) {
        Map<String, Integer> have = new TreeMap<>(Map.of(item, n));
        for (int depth = 1 + r.nextInt(3); depth > 0; depth--) {
            Map<String, Integer> next = new TreeMap<>();
            for (var e : have.entrySet()) {
                List<Recipe> rs = by.getOrDefault(e.getKey(), List.of()).stream().filter(x -> x.slots().stream().noneMatch(s -> s.contains(e.getKey()) || s.contains(item))).toList();
                if (rs.isEmpty()) { next.merge(e.getKey(), e.getValue(), Integer::sum); continue; }
                Recipe x = rs.get(r.nextInt(rs.size()));
                int times = (e.getValue() + x.count() - 1) / x.count();
                for (List<String> s : x.slots()) next.merge(s.stream().min(java.util.Comparator.comparing(rank::get)).orElseThrow(), times, Integer::sum);
            }
            have = next;
        }
        return have;
    }

    @Test void aPlanInOrder() { whole(few()); }
    @Test void aPlanInRounds() { rounds(few()); }
    @Test void whatThePartsAreThereForCanBeMade() { parts(few(), 1); }

    @Test void aPlanInOrderWithTheGamesRecipes() { whole(game()); }
    @Test void aPlanInRoundsWithTheGamesRecipes() { rounds(game()); }
    @Test void whatThePartsAreThereForCanBeMadeWithTheGamesRecipes() { parts(game(), 1); }

    @Test void whatThePartsOfTwoAreThereForCanBeMadeWithTheGamesRecipes() { parts(game(), 2); }

    @Test void thingsOfWoodWithAFewLogs() { wood(few()); }
    @Test void thingsOfWoodWithAFewLogsWithTheGamesRecipes() { wood(game()); }
}
