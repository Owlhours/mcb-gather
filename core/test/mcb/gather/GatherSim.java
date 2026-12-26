package mcb.gather;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * Plays plans on a virtual inventory, by the rules the client works under: only what is carried can be used, nothing goes below zero, tools wear
 * and break, a craft is
 * laid out in the grid by {@link MenuWork}, a furnace holds at most 64 of one kind to smelt and 64 of one fuel. Two ways: {@link #whole} plays one plan's
 * steps in order; {@link #rounds} plays the first step and plans again, as the client does. Both throw {@link Broken} at the first impossible step.
 */
final class GatherSim {
    static final class Broken extends RuntimeException { Broken(String m) { super(m); } }

    final Planner p;
    final Map<String, Integer> goal, inv, store;
    /** How many ticks each fuel burns. */
    final Map<String, Integer> burn;
    /** Uses left of the tool in hand, per kind. */
    final Map<String, Integer> wear = new HashMap<>();
    final Set<String> near = new HashSet<>();
    /** Furnaces standing near, and how long the smelting took. */
    int furnaces, ticks;
    final List<String> log = new ArrayList<>();
    /** Which kind a gather of any kind brings, and what is lost between rounds; null = the first kind, nothing lost. */
    Random rnd;
    boolean loses;
    /** The kinds a gather of any wood brings (null: all of them). */
    Set<String> woods;

    GatherSim(Planner p, Map<String, Integer> burn, Map<String, Integer> goal, Map<String, Integer> have, Map<String, Integer> stored) {
        this.p = p;
        this.burn = burn;
        this.goal = goal;
        inv = new LinkedHashMap<>(have);
        store = new LinkedHashMap<>(stored);
    }

    static int uses(String tool) {
        if (tool.startsWith("wooden_")) return 59;
        if (tool.startsWith("golden_")) return 32;
        if (tool.startsWith("stone_")) return 131;
        if (tool.startsWith("copper_")) return 190;
        if (tool.startsWith("iron_")) return 250;
        return 1561;
    }

    int has(String i) { return inv.getOrDefault(i, 0); }

    /** Uses up what the step says it uses. */
    private void use(Map<String, Integer> uses, Object step) {
        for (var e : uses.entrySet()) {
            if (has(e.getKey()) < e.getValue()) throw new Broken("short of " + e.getValue() + " " + e.getKey() + " for " + step + " in " + carried());
            inv.merge(e.getKey(), -e.getValue(), Integer::sum);
        }
    }

    private void station(Recipe.Station s, Object step) {
        if (s == Recipe.Station.HAND) return;
        String item = s == Recipe.Station.TABLE ? Planner.TABLE : Planner.FURNACE;
        if (near.contains(item)) return;
        if (has(item) <= 0) throw new Broken("no " + item + " for " + step + " in " + carried());
        inv.merge(item, -1, Integer::sum);
        near.add(item);
        if (s == Recipe.Station.FURNACE) furnaces = 1;
    }

    private Plan plan(Set<String> seen) {
        if (!near.contains(Planner.FURNACE)) furnaces = 0;
        else if (furnaces == 0) furnaces = 1;
        p.furnacesNear = furnaces;
        return p.plan(goal, inv, store, near, seen);
    }

    private void take(Step.Take t) {
        if (store.getOrDefault(t.item(), 0) < t.count()) throw new Broken("takes more than is stored: " + t + " of " + store);
        store.merge(t.item(), -t.count(), Integer::sum);
        inv.merge(t.item(), t.count(), Integer::sum);
    }

    private void craft(Recipe r, int times, Map<String, Integer> uses, Object step) {
        station(r.station(), step);
        int n = 0;
        for (int v : uses.values()) n += v;
        if (n != times * r.slots().size()) throw new Broken(step + " uses " + uses);
        use(uses, step);
        inv.merge(r.output(), r.count() * times, Integer::sum);
    }

    /** One craft step as the client does it: on a menu with the carried stacks in some order, laid out by {@link MenuWork}, as many as that allows. */
    private void click(Step.Craft c) {
        Recipe r = c.recipe();
        station(r.station(), c);
        MenuWorkTest.FakeMenu g = r.station() == Recipe.Station.HAND ? MenuWorkTest.FakeMenu.hand() : MenuWorkTest.FakeMenu.table();
        List<Map.Entry<String, Integer>> stacks = new ArrayList<>();
        // (beds do not stack: 64 of them in one slot lost all but one in the menu)
        for (var e : carried().entrySet()) for (int n = e.getValue(), max = MenuWorkTest.FakeMenu.max(e.getKey()); n > 0; n -= max) stacks.add(Map.entry(e.getKey(), Math.min(max, n)));
        if (rnd != null) java.util.Collections.shuffle(stacks, rnd);
        // (the inventory has 36 slots; what does not fit and is not used here is left out)
        stacks.sort((a, b) -> Boolean.compare(!c.uses().containsKey(a.getKey()), !c.uses().containsKey(b.getKey())));
        for (int i = 0; i < Math.min(36, stacks.size()); i++) g.with(stacks.get(i).getKey(), stacks.get(i).getValue());
        Map<String, Integer> before = g.carriedItems();
        List<java.util.Optional<List<String>>> cells = new ArrayList<>();
        for (List<String> s : r.slots()) cells.add(java.util.Optional.of(s));
        while (cells.size() < (r.station() == Recipe.Station.HAND ? 4 : 9)) cells.add(java.util.Optional.empty());
        MenuWork.Layout l = MenuWork.layout(g, cells, c.times(), c.uses(), g::is);
        if (l.times() == 0) throw new Broken("short of the ingredients for " + c + " (" + c.uses() + ") in " + carried());
        String bad = MenuWork.fill(g, l);
        if (bad != null) throw new Broken(bad + ": " + c + " in " + carried());
        Map<String, Integer> after = g.carriedItems();
        before.forEach((k, v) -> inv.merge(k, after.getOrDefault(k, 0) - v, Integer::sum));
        inv.merge(r.output(), r.count() * l.times(), Integer::sum);
    }

    private void smelt(Step.Smelt s) {
        int items = 0, fuel = 0;
        for (Step.Smelt.Load l : s.loads()) {
            if (l.items() > 64 || l.fuel() > 64) throw new Broken("more than a furnace takes: " + s + " " + s.loads());
            if ((long) l.fuel() * burn.get(s.fuel()) < (long) l.items() * s.recipe().ticks()) throw new Broken("not enough fuel in one furnace: " + s + " " + s.loads());
            items += l.items();
            fuel += l.fuel();
        }
        if (items != s.times() || fuel != s.fuelCount()) throw new Broken("the loads are not the step: " + s + " " + s.loads());
        if (s.loads().size() > p.maxFurnaces) throw new Broken("too many furnaces: " + s);
        if (s.uses().size() != 1) throw new Broken("a furnace takes one kind: " + s + " " + s.uses());
        station(Recipe.Station.FURNACE, s);
        for (; furnaces < s.loads().size(); furnaces++) {
            if (has(Planner.FURNACE) <= 0) throw new Broken("only " + furnaces + " furnaces for " + s + " in " + carried());
            inv.merge(Planner.FURNACE, -1, Integer::sum);
        }
        ticks += s.loads().stream().mapToInt(Step.Smelt.Load::items).max().orElse(0) * s.recipe().ticks();
        use(s.uses(), s);
        use(Map.of(s.fuel(), s.fuelCount()), s);
        inv.merge(s.recipe().output(), s.times(), Integer::sum);
    }

    /** Gathers up to n (less when the tool breaks); returns how many. */
    private int gather(Step.Gather g, int n) {
        List<String> here = woods == null ? g.anyOf() : g.anyOf().stream().filter(woods::contains).toList();
        if (here.isEmpty()) here = g.anyOf();
        String got = rnd == null ? g.item() : here.get(rnd.nextInt(here.size()));
        List<String> tools = g.source().tools();
        if (!tools.isEmpty()) {
            String t = null;
            for (String x : tools) if (has(x) > 0) { t = x; break; }
            if (t == null) throw new Broken("no tool for " + g + " in " + carried());
            // (a tool like it in the inventory takes over when one breaks)
            int left = 0;
            for (String x : tools) if (has(x) > 0) left += wear.getOrDefault(x, uses(x)) + (has(x) - 1) * uses(x);
            n = Math.min(n, left);
            for (int k = n; k > 0; ) {
                for (String x : tools) {
                    while (k > 0 && has(x) > 0) {
                        int u = wear.getOrDefault(x, uses(x)), d = Math.min(u, k);
                        k -= d;
                        if (d == u) { inv.merge(x, -1, Integer::sum); wear.remove(x); } else wear.put(x, u - d);
                    }
                }
            }
        }
        inv.merge(got, n, Integer::sum);
        return n;
    }

    Map<String, Integer> carried() {
        Map<String, Integer> m = new java.util.TreeMap<>(inv);
        m.values().removeIf(v -> v == 0);
        return m;
    }

    /** One plan, every step in order, and then the goal is carried (but for what the plan says it can't get). Tools do not wear here. */
    Plan whole(Set<String> seen) {
        Plan plan = plan(seen);
        List<Step> steps = plan.steps();
        // the first craft already holds the later crafts of its recipe up to the first step that is not a craft: those are not made twice
        int folded = plan.afterTakes().isEmpty() || !(plan.afterTakes().get(0) instanceof Step.Craft) ? -1 : steps.size() - plan.afterTakes().size();
        for (int i = 0; i < steps.size(); i++) {
            Step s = steps.get(i);
            if (s instanceof Step.Take t) take(t);
            else if (s instanceof Step.Craft c) {
                if (i == folded) {
                    int own = c.times();
                    Map<String, Integer> uses = new HashMap<>(c.uses());
                    for (int j = i + 1; j < steps.size() && steps.get(j) instanceof Step.Craft o; j++) {
                        if (!o.recipe().equals(c.recipe())) continue;
                        own -= o.times();
                        o.uses().forEach((k, v) -> uses.merge(k, -v, Integer::sum));
                    }
                    craft(c.recipe(), own, uses, c);
                } else craft(c.recipe(), c.times(), c.uses(), c);
            } else if (s instanceof Step.Smelt m) smelt(m);
            else if (s instanceof Step.Gather g) { wear.clear(); if (gather0(g) < 0) throw new Broken("no tool for " + g + " in " + carried()); }
            else if (s instanceof Step.Hunt h) hunt(h);
        }
        reached(plan);
        return plan;
    }

    private void hunt(Step.Hunt h) {
        if (has(h.tool()) <= 0) throw new Broken("no tool for " + h + " in " + carried());
        inv.merge(h.item(), h.count(), Integer::sum);
    }

    private int gather0(Step.Gather g) {
        if (!g.source().tools().isEmpty() && g.source().tools().stream().noneMatch(t -> has(t) > 0)) return -1;
        inv.merge(g.item(), g.count(), Integer::sum);
        return g.count();
    }

    private void reached(Plan plan) {
        for (var e : goal.entrySet()) {
            if (plan.cannot().containsKey(e.getKey())) {
                if (p.cost(e.getKey()) < Planner.INF) throw new Broken("given up though it can be got: " + e + ", " + plan.cannot());
                continue;
            }
            if (has(e.getKey()) < e.getValue()) throw new Broken("ends short of the goal: " + e + ", carried " + carried());
        }
        for (var e : inv.entrySet()) if (e.getValue() < 0) throw new Broken("below zero: " + e);
    }

    /** First step, plan again, until a plan has no steps; the rounds taken. */
    int rounds(Set<String> seen, int max) {
        for (int round = 1; round <= max; round++) {
            Plan plan = plan(seen);
            if (plan.done()) { reached(plan); return round; }
            log.add(plan.first().toString());
            Step s = plan.first();
            if (s instanceof Step.Take) { for (Step t : plan.steps()) if (t instanceof Step.Take k) take(k); }
            else if (s instanceof Step.Gather g) gather(g, g.count());
            else if (s instanceof Step.Hunt h) hunt(h);
            else if (s instanceof Step.Craft c) click(c);
            else if (s instanceof Step.Smelt m) smelt(m);
            if (rnd != null && rnd.nextInt(4) == 0) near.clear();   // (it walked away from its stations)
            if (loses && rnd.nextInt(4) == 0 && round < max / 2) {
                List<String> k = new ArrayList<>(carried().keySet());
                if (!k.isEmpty()) { String l = k.get(rnd.nextInt(k.size())); int n = 1 + rnd.nextInt(has(l)); inv.merge(l, -n, Integer::sum); log.add("(lost " + n + " " + l + ")"); }
            }
        }
        throw new Broken("no end after " + max + " rounds, last " + log.subList(Math.max(0, log.size() - 6), log.size()) + ", carried " + carried());
    }
}
