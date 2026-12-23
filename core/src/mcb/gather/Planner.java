package mcb.gather;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Works out how to get a bill of materials from what is carried: which items to gather, craft and smelt, in which
 * order, with which tools and stations. Plain Java, no game: the adapter gives it the game's recipes, the natural
 * sources ({@link Sources}) and the furnace fuels.
 *
 * <p>The method, in short (ideas from the survey of other gatherers, written fresh here):
 * <ul>
 *   <li>Every item has a cost: the cheapest of breaking a natural block for it, crafting it, or smelting it, each
 *       counted down to raw blocks (all items at once, relaxed until nothing gets cheaper, so loops in the recipe graph are harmless).</li>
 *   <li>What is carried is used first, then what storage holds (the base's chests, the supply containers), and
 *       only then is anything crafted or smelted, and only then gathered. Where the choice is open (any planks), an
 *       item that can be made at once from what is carried or stored wins. The goal's own items are set aside before
 *       anything else may use them.</li>
 *   <li>Where the choice is open and has to be gathered, the gather is open too: a slot that takes any planks (the
 *       crafting table, sticks, wooden tools, planks as fuel) gathers any log ({@link Step.Gather#anyOf()}), the kind
 *       seen near or already carried first, so the bot does not hunt oak (first in the game's #planks) while standing
 *       among spruce. An item the goal names (oak planks) still comes from its own logs only.</li>
 *   <li>What storage gives is listed as {@link Step.Take} steps, first in the plan, one per item, and only as many as
 *       the plan uses: nothing else in storage is touched.</li>
 *   <li>The rest is expanded depth first: a step's tools, station and ingredients come before the step. Tools and
 *       stations are kept, not used up; a station already standing near the player counts as had.</li>
 *   <li>The executor does only the first step and plans again from what it then carries, so lost or extra items, a
 *       broken tool or a station left behind are noticed every round.</li>
 * </ul>
 * Items it cannot get (no natural source v1 knows, or only through such an item) are listed in {@link Plan#cannot()}
 * with a reason, and left out of the steps.
 */
public final class Planner {
    public static final double INF = Double.POSITIVE_INFINITY;
    private static final int MAX_DEPTH = 24;
    public static final String TABLE = "crafting_table", FURNACE = "furnace";
    private static final String NO_WAY = "no way to get ";
    private static final List<String> TOOLS = List.of("_pickaxe", "_axe", "_shovel", "_hoe", "_sword", "_spear", "bow", "fishing_rod");

    private final Map<String, List<Recipe>> byOutput = new HashMap<>();
    private final Map<String, Source> sources;
    private final Map<String, Integer> fuelTicks;
    /** Tools and stations: never burnt as fuel. */
    private final Set<String> kept = new HashSet<>();

    /** Per plan: blocks the executor has seen near the player (null = don't know: everything counts as near). */
    private Set<String> seen;

    /**
     * @param recipes   the game's recipes (crafting and furnace)
     * @param sources   item -> where it is broken out of the world
     * @param fuelTicks item -> how many ticks it burns in a furnace
     */
    public Planner(List<Recipe> recipes, Map<String, Source> sources, Map<String, Integer> fuelTicks) {
        for (Recipe r : recipes) byOutput.computeIfAbsent(r.output(), k -> new ArrayList<>()).add(r);
        this.sources = sources;
        this.fuelTicks = fuelTicks;
        for (Source s : sources.values()) kept.addAll(s.tools());
        // (the game's fuels include wooden tools of every kind, not only the pickaxes a source asks for)
        for (String f : fuelTicks.keySet()) for (String t : TOOLS) if (f.endsWith(t)) kept.add(f);
        kept.add(TABLE);
        kept.add(FURNACE);
    }

    public Map<String, Source> sources() { return sources; }

    /** What can be made from {@link Sources#FUEL_RAWS}: the only things burnt. */
    private Set<String> burnable;

    private boolean burns(String item) {
        if (burnable == null) {
            burnable = new HashSet<>();
            for (String s : sources.keySet()) if (Sources.FUEL_RAWS.contains(s)) burnable.add(s);
            for (boolean more = true; more; ) {
                more = false;
                for (var e : byOutput.entrySet()) {
                    if (burnable.contains(e.getKey())) continue;
                    for (Recipe r : e.getValue()) {
                        if (r.slots().stream().allMatch(slot -> slot.stream().anyMatch(burnable::contains))) { burnable.add(e.getKey()); more = true; break; }
                    }
                }
            }
        }
        return burnable.contains(item);
    }

    // ---------------------------------------------------------------------------------------------------------- costs

    /** The cheapest way to get one {@code item}, in crafts; {@link #INF} if v1 can't get it. */
    public double cost(String item) {
        if (costs == null) computeCosts();
        return costs.getOrDefault(item, INF);
    }

    /** Every item's cost at once, by relaxing until nothing gets cheaper (loops in the recipe graph cost nothing extra). */
    private Map<String, Double> costs;
    private double fuelPerTick = INF;

    private void computeCosts() {
        costs = new HashMap<>();
        fuelPerTick = INF;
        for (int round = 0; round < 64; round++) {
            boolean changed = false;
            for (Source src : sources.values()) {
                double c = gatherCost(src);
                if (c < costs.getOrDefault(src.item(), INF)) { costs.put(src.item(), c); changed = true; }
            }
            for (var e : byOutput.entrySet()) {
                for (Recipe r : e.getValue()) {
                    double c = recipeCost(r);
                    if (c < costs.getOrDefault(e.getKey(), INF) - 1e-9) { costs.put(e.getKey(), c); changed = true; }
                }
            }
            double f = INF;
            for (var e : fuelTicks.entrySet()) {
                if (kept.contains(e.getKey()) || e.getValue() < 100 || !burns(e.getKey())) continue;
                f = Math.min(f, costs.getOrDefault(e.getKey(), INF) / e.getValue());
            }
            if (f < fuelPerTick - 1e-12) { fuelPerTick = f; changed = true; }
            if (!changed) break;
        }
    }

    private double gatherCost(Source src) {
        double c = src.cost();
        if (seen != null) {
            boolean near = false;
            for (String b : src.blocks()) if (seen.contains(b)) { near = true; break; }
            if (!near) c *= 4;
        }
        if (!src.tools().isEmpty()) {
            double tool = INF;
            for (String t : src.tools()) if (!madeFrom(t, src.item())) tool = Math.min(tool, costs.getOrDefault(t, INF));
            if (tool == INF) return INF;
            c += tool * 0.05;   // a tool is made once and used for many blocks
        }
        return c;
    }

    /** Every recipe for {@code tool} takes {@code item} (as one choice of a slot): the tool can't be the way to the item. */
    private boolean madeFrom(String tool, String item) {
        List<Recipe> rs = byOutput.getOrDefault(tool, List.of());
        if (rs.isEmpty()) return false;
        for (Recipe r : rs) {
            boolean uses = false;
            for (List<String> slot : r.slots()) if (slot.contains(item)) { uses = true; break; }
            if (!uses) return false;
        }
        return true;
    }

    private double recipeCost(Recipe r) {
        double sum = 0;
        for (List<String> slot : r.slots()) {
            double s = optionCost(slot);
            if (s == INF) return INF;
            sum += s;
        }
        if (r.station() == Recipe.Station.FURNACE) {
            if (fuelPerTick == INF) return INF;
            return sum + 2 + fuelPerTick * r.ticks();
        }
        return (sum + 0.5) / r.count();
    }

    private double optionCost(List<String> options) {
        double best = INF;
        for (String o : options) best = Math.min(best, costs.getOrDefault(o, INF));
        return best;
    }

    // ------------------------------------------------------------------------------------------------------ any kind

    /**
     * How one {@code item} comes down to a raw item through recipes of one ingredient each (planks from a log), the
     * cheapest way: the raw item, how many of it one item takes, and the items on the way (the raw one included).
     */
    record Chain(String raw, double per, Set<String> items) { }

    /** The raw items that will do for a need, and every item on their chains. */
    record AnyKind(Set<String> raws, Set<String> chain) { }

    /** The {@link Chain} of {@code item}, or null (a recipe of several ingredients, a furnace, or no way). */
    Chain chain(String item) { return chain(item, 0); }

    private Chain chain(String item, int depth) {
        double c = cost(item);
        if (c == INF || depth > 6) return null;
        Source src = sources.get(item);
        if (src != null && gatherCost(src) <= c + 1e-9) return new Chain(item, 1, Set.of(item));
        for (Recipe r : byOutput.getOrDefault(item, List.of())) {
            if (r.station() == Recipe.Station.FURNACE || Math.abs(recipeCost(r) - c) > 1e-9) continue;
            if (new HashSet<>(r.slots()).size() != 1) return null;
            List<String> slot = r.slots().get(0);
            String o = null;
            for (String x : slot) if (o == null || cost(x) < cost(o)) o = x;
            Chain down = chain(o, depth + 1);
            if (down == null) return null;
            Set<String> items = new HashSet<>(down.items());
            items.add(item);
            items.addAll(slot);   // the slot's other choices (oak wood, stripped logs) are on the way too
            return new Chain(down.raw(), down.per() * r.slots().size() / r.count(), items);
        }
        return null;
    }

    /** The raw items for n of an item that has a {@link Chain}, in whole crafts at each level (7 slabs: 2 crafts, 6 planks, 2 logs). */
    private int rawFor(String item, int n) {
        double c = cost(item);
        Source src = sources.get(item);
        if (src != null && gatherCost(src) <= c + 1e-9) return n;
        for (Recipe r : byOutput.getOrDefault(item, List.of())) {
            if (r.station() == Recipe.Station.FURNACE || Math.abs(recipeCost(r) - c) > 1e-9) continue;
            String o = null;
            for (String x : r.slots().get(0)) if (o == null || cost(x) < cost(o)) o = x;
            return rawFor(o, (n + r.count() - 1) / r.count() * r.slots().size());
        }
        return Integer.MAX_VALUE;
    }

    /**
     * When the options of a need are interchangeable (each a chain of one-ingredient recipes down to its own raw item,
     * at the same rate: any planks, 4 from any log), the raw items any of which will do; null when there is only one.
     */
    AnyKind anyKind(List<String> options, String best) {
        Chain b = chain(best);
        if (b == null) return null;
        Set<String> raws = new java.util.LinkedHashSet<>(), on = new HashSet<>();
        raws.add(b.raw());
        on.addAll(b.items());
        for (String o : options) {
            Chain ch = chain(o);
            if (ch == null || Math.abs(ch.per() - b.per()) > 1e-9) continue;
            if (!sources.get(ch.raw()).tools().equals(sources.get(b.raw()).tools())) continue;   // one tool for every kind
            raws.add(ch.raw());
            on.addAll(ch.items());
        }
        if (raws.size() < 2) return null;
        on.addAll(options);
        return new AnyKind(raws, on);
    }

    /** One source for several raw items (same tools, see {@link #anyKind}): every block of each, the first one's cost. */
    Source merged(List<String> items) {
        Source first = sources.get(items.get(0));
        List<String> blocks = new ArrayList<>();
        for (String i : items) for (String b : sources.get(i).blocks()) if (!blocks.contains(b)) blocks.add(b);
        return new Source(first.item(), blocks, first.tools(), first.cost());
    }

    // ---------------------------------------------------------------------------------------------------------- plans

    /** The plan being built: a virtual inventory and the steps so far. */
    private final class Draft {
        final Map<String, Integer> inv;
        /** What storage still holds (after this plan's takes). */
        final Map<String, Integer> store;
        /** What this plan takes from storage, in the order first needed. */
        final Map<String, Integer> took = new LinkedHashMap<>();
        final List<Step> steps = new ArrayList<>();
        final Set<Recipe.Station> stationReady = new HashSet<>();

        Draft(Map<String, Integer> have, Map<String, Integer> stored) { inv = new HashMap<>(have); store = new HashMap<>(stored); }

        /** What goal items will use up of things that can't be got again (crimson planks): not for a slot that takes something else as well. */
        final Map<String, Integer> reserved = new HashMap<>();

        /** How many of {@code item}, carried or stored, are not {@link #reserved}. */
        int free(String item) { return sparing && cost(item) == INF ? 0 : Math.max(0, has(item) + stored(item) - reserved.getOrDefault(item, 0)); }

        /** Nothing that can't be got again is used where something that can be got will do ({@link #reserve}). */
        boolean sparing;

        int stored(String item) { return store.getOrDefault(item, 0); }

        /** Takes up to n of {@code item} out of storage into the (virtual) inventory; returns how many. */
        int fromStore(String item, int n) {
            int t = Math.min(stored(item), n);
            if (t <= 0) return 0;
            store.put(item, stored(item) - t);
            took.merge(item, t, Integer::sum);
            add(item, t);
            return t;
        }

        int has(String item) { return inv.getOrDefault(item, 0); }

        void add(String item, int n) { inv.merge(item, n, Integer::sum); }

        int take(String item, int n) {
            int t = Math.min(has(item), n);
            if (t > 0) inv.put(item, has(item) - t);
            return t;
        }

        private int use(String item, int n, Map<String, Integer> used) {
            int t = take(item, n);
            if (t > 0) used.merge(item, t, Integer::sum);
            return t;
        }

        /** Use up n of any of {@code options}: what is carried first, then what is stored, then get the rest the cheapest way; {@code used}: of which kind how many. */
        void need(List<String> options, int n, int depth, Map<String, Integer> used) {
            // where something that can be got will do as well, what a goal item needs and can't be got again is left alone
            boolean open = (sparing || !reserved.isEmpty()) && optionCost(options) < INF;
            for (String o : options) {
                int t = use(o, open ? Math.min(n, free(o)) : n, used);
                if (!open) reserved.computeIfPresent(o, (k, r) -> r > t ? r - t : null);
                n -= t;
                if (n == 0) return;
            }
            for (String o : options) {
                int t = use(o, fromStore(o, open ? Math.min(n, free(o)) : n), used);
                if (!open) reserved.computeIfPresent(o, (k, r) -> r > t ? r - t : null);
                n -= t;
                if (n == 0) return;
            }
            String best = null;
            double bc = INF;
            for (String o : options) if ((!open || cost(o) < INF) && madeFromHand(o, n) != null) { obtain(o, n, depth); use(o, n, used); return; }
            // no one kind makes them all, but together they do: an oak and a birch log are the 8 planks of a chest
            if (options.size() > 1) {
                Map<String, Integer> each = new LinkedHashMap<>();
                int left = n;
                for (String o : options) {
                    if (left == 0) break;
                    if (open && cost(o) == INF) continue;
                    int k = 0;
                    for (int hi = left; k < hi; ) { int mid = (k + hi + 1) / 2; if (madeFromHand(o, mid) != null) k = mid; else hi = mid - 1; }
                    if (k > 0) each.put(o, k);
                    left -= k;
                }
                if (left == 0) for (var e : each.entrySet()) { obtain(e.getKey(), e.getValue(), depth); n -= use(e.getKey(), e.getValue(), used); }
                if (n == 0) return;
            }
            // the raw items of one kind are there for all of it (logs for planks for slabs): that kind, though another costs less to get
            if (options.size() > 1) for (String o : options) {
                Chain ch = cost(o) == INF ? null : chain(o);
                if (ch != null && ch.per() < 1 && free(ch.raw()) >= rawFor(o, n)) { best = o; break; }
            }
            boolean bestHad = false;
            if (best == null) for (String o : options) {
                double c = cost(o);
                if (c == INF) continue;
                // equal costs (no wood in sight: every kind costs the same): the kind already partly carried or stored
                Chain ch = c <= bc + 1e-9 ? chain(o) : null;
                boolean had = ch != null && (has(ch.raw()) + stored(ch.raw()) > 0 || ch.items().stream().anyMatch(i -> has(i) + stored(i) > 0));
                if (c < bc - 1e-9 || (c <= bc + 1e-9 && had && !bestHad)) { bc = c; best = o; bestHad = had; }
            }
            if (best == null) for (String o : options) if (!making.contains(o) && fromHand(o, n) != null) { best = o; break; }
            if (best == null) throw new IllegalStateException("no way to get any of " + options);
            AnyKind outer = anyKind;
            AnyKind mine = anyKind(options, best);
            if (mine != null) anyKind = mine;
            else if (anyKind != null && !anyKind.chain().containsAll(options)) anyKind = null;
            try {
                obtain(best, n, depth);
            } finally {
                anyKind = outer;
            }
            use(best, n, used);
        }

        /** Make n more of {@code item} be carried. */
        void obtain(String item, int n, int depth) {
            if (depth > MAX_DEPTH) throw new IllegalStateException("too deep at " + item);
            AnyKind outer = anyKind;
            if (anyKind != null && !anyKind.chain().contains(item)) anyKind = null;   // a tool or station on the way: its own needs
            boolean first = making.add(item);
            try {
                obtain0(item, n, depth);
            } finally {
                anyKind = outer;
                if (first) making.remove(item);
            }
        }

        private void obtain0(String item, int n, int depth) {
            n -= fromStore(item, n);
            if (n <= 0) return;
            Source src = sources.get(item);
            Recipe best = madeFromHand(item, n);
            double bc = best != null ? 0 : src == null ? INF : gatherCost(src);
            if (best == null) {
                for (Recipe r : byOutput.getOrDefault(item, List.of())) {
                    double c = recipeCost(r);
                    if (c < bc) { bc = c; best = r; }
                }
            }
            if (bc == INF && (best = fromHand(item, n)) == null) throw new IllegalStateException(NO_WAY + item);
            if (best == null) {
                if (!src.tools().isEmpty()) hold(src.tools(), item, n, depth + 1);
                gather(src, n);
                add(item, n);
                return;
            }
            if (best.station() == Recipe.Station.FURNACE) {
                station(Recipe.Station.FURNACE, depth + 1);
                Map<String, Integer> used = new LinkedHashMap<>();
                need(best.slots().get(0), n, depth + 1, used);
                // a furnace takes 64 at a time: with more in one step, the fuel for the rest goes in as well and what is left of it stays there.
                // And one kind at a time (sand, then red sand)
                for (var e : used.entrySet()) for (int left = e.getValue(); left > 0; left -= 64) load(best, e.getKey(), Math.min(64, left), depth);
                add(item, n);
                return;
            }
            if (best.station() == Recipe.Station.TABLE) station(Recipe.Station.TABLE, depth + 1);
            int times = (n + best.count() - 1) / best.count();
            // identical slots together (a pickaxe's three planks are one need of 3)
            Map<List<String>, Integer> slots = new LinkedHashMap<>();
            for (List<String> s : best.slots()) slots.merge(s, times, Integer::sum);
            Map<String, Integer> used = new LinkedHashMap<>();
            // what can't be got first: getting the others may use it up (a hanging sign's stripped logs, sawn to planks for its chains' furnace)
            for (var e : slots.entrySet()) if (optionCost(e.getKey()) == INF) need(e.getKey(), e.getValue(), depth + 1, used);
            for (var e : slots.entrySet()) if (optionCost(e.getKey()) < INF) need(e.getKey(), e.getValue(), depth + 1, used);
            steps.add(new Step.Craft(best, times, used));
            add(item, times * best.count());
        }

        /** One load of the furnace, at most a stack: its fuel, and the smelt (the input is had). */
        private void load(Recipe best, String input, int n, int depth) {
            // fuel: one kind (the furnace's slot holds one), carried first (the cheapest per tick), else the cheapest to get
            int ticks = n * best.ticks();
            String fuel = null;
            double fc = INF;
            for (var e : fuelTicks.entrySet()) {
                String f = e.getKey();
                if (kept.contains(f) || !burns(f) || e.getValue() < 100) continue;
                int units = (ticks + e.getValue() - 1) / e.getValue();
                if (units <= 64 && free(f) >= units) {   // (its slot takes 64 too: 64 to smelt on sticks would stop half way)
                    double c = cost(f) / e.getValue() - 1e6;   // carried wins
                    if (c < fc) { fc = c; fuel = f; }
                }
            }
            // logs burn no longer than one of the four planks they make: sawn up first
            if (fuel != null) for (var e : fuelTicks.entrySet()) {
                String f = e.getKey(), log = fuel;
                int units = (ticks + e.getValue() - 1) / e.getValue();
                if (kept.contains(f) || !burns(f) || e.getValue() < 100 || units > 64) continue;
                Recipe r = madeFromHand(f, units - Math.min(units, free(f)));
                if (r == null || r.station() != Recipe.Station.HAND || r.slots().size() != 1 || !r.slots().get(0).contains(log)) continue;
                if (r.count() * e.getValue() > fuelTicks.get(log)) { fuel = f; break; }
            }
            List<String> fuels = null;
            if (fuel == null) {
                for (var e : fuelTicks.entrySet()) {
                    String f = e.getKey();
                    if (kept.contains(f) || !burns(f) || e.getValue() < 100 || ticks > 64 * e.getValue()) continue;
                    double c = cost(f) / e.getValue();
                    if (c < fc) { fc = c; fuel = f; }
                }
                Chain fch = fuel == null ? null : chain(fuel);
                if (fch != null) {
                    // to be got: the fuels that burn as long and come the same way are choices too (any planks)
                    fuels = new ArrayList<>();
                    fuels.add(fuel);
                    for (var e : fuelTicks.entrySet()) {
                        String f = e.getKey();
                        if (f.equals(fuel) || kept.contains(f) || !burns(f) || !e.getValue().equals(fuelTicks.get(fuel))) continue;
                        Chain ch = chain(f);
                        if (ch != null && Math.abs(ch.per() - fch.per()) < 1e-9) fuels.add(f);
                    }
                }
            }
            if (fuel == null) throw new IllegalStateException("no fuel");
            int units = (ticks + fuelTicks.get(fuel) - 1) / fuelTicks.get(fuel);
            // among such fuels one kind is topped up, not a few of each: 4 oak and 3 birch planks do not burn together. The kind the
            // rest of which can be made at once, else the one most is there of
            AnyKind outer = anyKind;
            if (fuels != null) {
                int most = -1;
                for (String f : fuels) {
                    int there = Math.min(units, has(f) + stored(f));
                    int k = 0;   // and what can be made of what is there: 10 birch logs are 40 birch planks
                    for (int hi = units - there; k < hi; ) { int mid = (k + hi + 1) / 2; if (madeFromHand(f, mid) != null) k = mid; else hi = mid - 1; }
                    there += k;
                    if (there > most) { most = there; fuel = f; }
                }
                AnyKind k = anyKind(fuels, fuel);
                if (k != null) anyKind = k;
            }
            try {
                need(List.of(fuel), units, depth + 1, new HashMap<>());
            } finally {
                anyKind = outer;
            }
            steps.add(new Step.Smelt(best, n, fuel, units, Map.of(input, n)));
        }

        /**
         * A crafting recipe for n of {@code item} whose ingredients are all carried or stored now (the first such), or
         * null. Storage before gathering also where the plan could take another way (planks from the stored logs). For an item that can be got
         * nothing is taken that a goal item needs and can't be got again.
         */
        Recipe madeFromHand(String item, int n) {
            boolean open = cost(item) < INF;
            for (Recipe r : byOutput.getOrDefault(item, List.of())) {
                if (r.station() == Recipe.Station.FURNACE) continue;
                int times = (n + r.count() - 1) / r.count();
                Map<List<String>, Integer> slots = new LinkedHashMap<>();
                for (List<String> sl : r.slots()) slots.merge(sl, times, Integer::sum);
                boolean ok = true;
                Map<String, Integer> used = new HashMap<>();
                for (var e : slots.entrySet()) {
                    int left = e.getValue();
                    for (String o : e.getKey()) {
                        int avail = (open ? free(o) : has(o) + stored(o)) - used.getOrDefault(o, 0);
                        int t = Math.min(Math.max(0, avail), left);
                        used.merge(o, t, Integer::sum);
                        left -= t;
                    }
                    if (left > 0) { ok = false; break; }
                }
                if (ok) return r;
            }
            return null;
        }

        /**
         * For an item with no cost (its raw item can't be got): a recipe whose ingredients are carried or stored, can be got, or can be
         * made in turn from what is there by such recipes (quartz to quartz blocks to stairs, raw gold smelted for a gold block), or null.
         */
        Recipe fromHand(String item, int n) {
            tries = 0;
            Set<String> on = new HashSet<>(making);
            on.remove(item);
            return cost(item) < INF ? null : fromHand(item, n, new HashMap<>(), on);
        }

        /** What is being made now, down to the current step: no way to itself either. */
        private final Set<String> making = new HashSet<>();

        private int tries;

        /** {@code used}: what the ways looked at so far use up; {@code on}: the items being made (no item is a way to itself). */
        private Recipe fromHand(String item, int n, Map<String, Integer> used, Set<String> on) {
            if (on.size() >= 8 || ++tries > 5000 || !there().contains(item) || !on.add(item)) return null;
            try {
                for (Recipe r : byOutput.getOrDefault(item, List.of())) {
                    int times = (n + r.count() - 1) / r.count();
                    Map<List<String>, Integer> slots = new LinkedHashMap<>();
                    for (List<String> sl : r.slots()) slots.merge(sl, times, Integer::sum);
                    Map<String, Integer> u = new HashMap<>(used);
                    boolean ok = true;
                    for (var e : slots.entrySet()) {
                        int left = e.getValue();
                        for (String o : e.getKey()) {
                            int t = Math.min(Math.max(0, has(o) + stored(o) - u.getOrDefault(o, 0)), left);
                            u.merge(o, t, Integer::sum);
                            left -= t;
                        }
                        if (left == 0 || optionCost(e.getKey()) < INF) continue;
                        ok = false;
                        for (String o : e.getKey()) if (fromHand(o, left, u, on) != null) { ok = true; break; }
                        if (!ok) break;
                    }
                    if (!ok) continue;
                    used.clear();
                    used.putAll(u);
                    used.merge(item, n - times * r.count(), Integer::sum);   // what is made beyond n is there for the next need
                    return r;
                }
                return null;
            } finally {
                on.remove(item);
            }
        }

        /** Everything there is some of, or that can be got, or made from these (amounts aside): keeps {@link #fromHand} off the rest of the recipes. */
        private Set<String> there;

        private Set<String> there() {
            if (there != null) return there;
            there = new HashSet<>();
            inv.forEach((k, v) -> { if (v > 0) there.add(k); });
            store.forEach((k, v) -> { if (v > 0) there.add(k); });
            for (var e : costs.entrySet()) if (e.getValue() < INF) there.add(e.getKey());
            for (boolean more = true; more; ) {
                more = false;
                for (var e : byOutput.entrySet()) {
                    if (there.contains(e.getKey())) continue;
                    for (Recipe r : e.getValue()) {
                        boolean all = true;
                        for (List<String> sl : r.slots()) if (sl.stream().noneMatch(there::contains)) { all = false; break; }
                        if (all) { there.add(e.getKey()); more = true; break; }
                    }
                }
            }
            return there;
        }

        /** One of {@code tools} carried (kept, not used up). */
        void hold(List<String> tools, String forItem, int n, int depth) {
            // (0.9.9) a wooden tool lasts 59 blocks: a step of more than 45 wants a second one (some runs
            // ran a pickaxe out on 56 cobblestone and dug the way out by hand, 7.5 s a block)
            int want = n > 45 || longDig ? 2 : 1;
            if (want == 1) for (String t : tools) if (t.startsWith("wooden_")) oneWooden = true;
            for (String t : tools) if (has(t) >= want || has(t) > 0 && !t.startsWith("wooden_")) return;
            for (String t : tools) if (stored(t) > 0) { fromStore(t, Sources.DEEP.contains(forItem) ? 2 : 1); return; }
            String best = null;
            double bc = INF;
            for (String t : tools) {
                if (madeFrom(t, forItem)) continue;   // a stone pickaxe is no way to the first cobblestone
                double c = cost(t);
                if (c < bc) { bc = c; best = t; }
            }
            if (best == null) throw new IllegalStateException("no tool among " + tools);
            // (deep ores) none carried: two, as breaking the only one far below the surface means the climb and back
            obtain(best, best.startsWith("wooden_") ? Math.max(1, want - has(best)) : Sources.DEEP.contains(forItem) ? 2 : 1, depth);
        }

        /** A station to use: one standing nearby, one carried (placed when used), or made. */
        void station(Recipe.Station s, int depth) {
            if (stationReady.contains(s)) return;
            String item = s == Recipe.Station.TABLE ? TABLE : FURNACE;
            if (has(item) > 0) take(item, 1);
            else {
                obtain(item, 1, depth);
                take(item, 1);
            }
            stationReady.add(s);
        }

        void gather(Source src, int n) {
            List<String> any = List.of(src.item());
            Source from = src;
            if (anyKind != null && anyKind.raws().contains(src.item())) {
                // any kind will do: this kind first (the cheapest, or the one carried), then the others by cost
                List<String> k = new ArrayList<>(anyKind.raws());
                k.remove(src.item());
                k.sort((a, b) -> Double.compare(cost(a), cost(b)));
                k.add(0, src.item());
                any = List.copyOf(k);
                from = merged(any);
            }
            for (int i = 0; i < steps.size(); i++) {
                // the same item gathered once for everything (its tool is had by then: it came before the first)
                if (steps.get(i) instanceof Step.Gather g && g.item().equals(src.item()) && g.anyOf().equals(any)) {
                    steps.set(i, g.withCount(g.count() + n));
                    return;
                }
            }
            steps.add(new Step.Gather(src.item(), n, from, any));
        }

        /** While a need's options are interchangeable down to raw items (any planks: any log), the raw items that will do. */
        AnyKind anyKind;
    }

    /**
     * Plans getting {@code goal} (item -> count) from {@code have} (item -> count carried).
     *
     * @param stationsNear the stations ({@link #TABLE}, {@link #FURNACE}) standing near the player now
     * @param seenBlocks   natural blocks seen near the player (cheaper to get); null if not known
     */
    public Plan plan(Map<String, Integer> goal, Map<String, Integer> have, Set<String> stationsNear, Set<String> seenBlocks) {
        return plan(goal, have, Map.of(), stationsNear, seenBlocks);
    }

    /**
     * Plans getting {@code goal} from what is carried ({@code have}) and what storage holds ({@code stored}, item ->
     * count, all containers summed). The plan's {@link Step.Take} steps come first: what to take out of storage.
     */
    public Plan plan(Map<String, Integer> goal, Map<String, Integer> have, Map<String, Integer> stored, Set<String> stationsNear, Set<String> seenBlocks) {
        longDig = oneWooden = false;
        Plan plan = plan1(goal, have, stored, stationsNear, seenBlocks);
        if (!oneWooden) return plan;
        // the blocks one wooden pickaxe is for come from several needs (40 cobblestone for the goal, 24 to smelt, 8 for the furnace): more than
        // it lasts in all, and the plan is made again with two
        int dug = 0;
        for (Step s : plan.steps()) {
            if (s instanceof Step.Craft c && c.recipe().output().endsWith("_pickaxe") && !c.recipe().output().startsWith("wooden_")) break;   // (the rest is dug with that)
            if (s instanceof Step.Gather g && g.source().tools().stream().anyMatch(t -> t.startsWith("wooden_"))) dug += g.count();
        }
        if (dug <= 45) return plan;
        longDig = true;
        return plan1(goal, have, stored, stationsNear, seenBlocks);
    }

    /** Per plan: one wooden tool will not last for all it has to dig; and whether the plan made do with one. */
    private boolean longDig, oneWooden;

    private Plan plan1(Map<String, Integer> goal, Map<String, Integer> have, Map<String, Integer> stored, Set<String> stationsNear, Set<String> seenBlocks) {
        seen = seenBlocks;
        computeCosts();
        Draft d = new Draft(have, stored);
        if (stationsNear.contains(TABLE)) d.stationReady.add(Recipe.Station.TABLE);
        if (stationsNear.contains(FURNACE)) d.stationReady.add(Recipe.Station.FURNACE);
        // the goal's own items first: nothing else may use them
        Map<String, Integer> rest = new LinkedHashMap<>(), missing = new LinkedHashMap<>();
        for (var e : goal.entrySet()) {
            int left = e.getValue() - d.take(e.getKey(), e.getValue());
            if (left > 0) missing.put(e.getKey(), left);
            left -= d.take(e.getKey(), d.fromStore(e.getKey(), left));
            if (left > 0) rest.put(e.getKey(), left);
        }
        Map<String, String> cannot = new LinkedHashMap<>();
        for (var e : rest.entrySet()) {
            if (cost(e.getKey()) == INF && d.fromHand(e.getKey(), e.getValue()) == null) cannot.put(e.getKey(), why(e.getKey(), 0));
        }
        reserve(d, rest, cannot.keySet());
        // the cheapest first is not needed for correctness; the goal's order is kept (deterministic)
        for (var e : rest.entrySet()) {
            if (cannot.containsKey(e.getKey())) continue;
            Map<String, Integer> inv0 = new HashMap<>(d.inv), reserved0 = new HashMap<>(d.reserved), store0 = new HashMap<>(d.store), took0 = new LinkedHashMap<>(d.took);
            List<Step> steps0 = new ArrayList<>(d.steps);
            Set<Recipe.Station> ready0 = new HashSet<>(d.stationReady);
            try {
                d.obtain(e.getKey(), e.getValue(), 0);
                d.take(e.getKey(), e.getValue());
            } catch (IllegalStateException x) {
                // a way the costs promised and the expansion could not follow: this item is left out, the rest planned
                d.inv.clear();
                d.inv.putAll(inv0);
                d.reserved.clear();
                d.reserved.putAll(reserved0);
                d.store.clear();
                d.store.putAll(store0);
                d.took.clear();
                d.took.putAll(took0);
                // (the steps as they were: an earlier gather may have been raised for it; and no station it was to make)
                d.steps.clear();
                d.steps.addAll(steps0);
                d.stationReady.clear();
                d.stationReady.addAll(ready0);
                String m = String.valueOf(x.getMessage());
                cannot.put(e.getKey(), m.startsWith(NO_WAY) ? why(m.substring(NO_WAY.length()), 0) : "the planner found no way (" + m + ")");
            }
        }
        List<Step> steps = d.steps;
        // the first step does all of its kind at once: every later craft of the same recipe is folded into it, up to
        // the first step that is not a craft (a gather or smelt after it may be what the later crafts need: 4 logs
        // stored, the 5th gathered, then planks)
        if (!steps.isEmpty()) {
            Step first = steps.get(0);
            if (first instanceof Step.Craft c) {
                int t = 0;
                Map<String, Integer> uses = new LinkedHashMap<>();
                for (Step s : steps) {
                    if (!(s instanceof Step.Craft o)) break;
                    if (!o.recipe().equals(c.recipe())) continue;
                    t += o.times();
                    o.uses().forEach((k, v) -> uses.merge(k, v, Integer::sum));
                }
                steps.set(0, new Step.Craft(c.recipe(), t, uses));
            }
        }
        // what storage gives comes first: nothing in the plan depends on anything before it
        List<Step> all = new ArrayList<>();
        for (var e : d.took.entrySet()) all.add(new Step.Take(e.getKey(), e.getValue()));
        all.addAll(steps);
        return new Plan(all, cannot, missing, new LinkedHashMap<>(d.took));
    }

    /** Sets aside what the goal items that can only be made from what is there will use up: each is planned once on a copy, its stations given. */
    private void reserve(Draft d, Map<String, Integer> rest, Set<String> cannot) {
        Draft dry = new Draft(d.inv, d.store);
        dry.stationReady.addAll(List.of(Recipe.Station.TABLE, Recipe.Station.FURNACE));
        dry.sparing = true;
        for (var e : rest.entrySet()) {
            if (cost(e.getKey()) < INF || cannot.contains(e.getKey())) continue;
            Map<String, Integer> before = new HashMap<>(dry.inv);
            dry.store.forEach((k, v) -> before.merge(k, v, Integer::sum));
            try {
                dry.obtain(e.getKey(), e.getValue(), 0);
            } catch (IllegalStateException x) {
                continue;   // (the plan itself says why)
            }
            for (var b : before.entrySet()) {
                int used = b.getValue() - dry.has(b.getKey()) - dry.stored(b.getKey());
                if (used > 0 && cost(b.getKey()) == INF) d.reserved.merge(b.getKey(), used, Integer::sum);
            }
        }
    }

    /** Why v1 can't get an item: the first raw item down its cheapest-looking recipe that it can't get. */
    String why(String item, int depth) {
        if (Sources.MOB.contains(item)) return "needs mobs";
        if (Sources.OTHER_DIMENSION.contains(item)) return "needs the nether or the end";
        if (depth < 4) {
            for (Recipe r : byOutput.getOrDefault(item, List.of())) {
                for (List<String> slot : r.slots()) {
                    if (optionCost(slot) < INF) continue;
                    String o = slot.get(0);
                    return "needs " + o + " (" + why(o, depth + 1) + ")";
                }
            }
        }
        Source s = sources.get(item);
        if (s != null) return "needs a tool v1 can't make (" + String.join(" or ", s.tools()) + ")";
        return byOutput.containsKey(item) ? "no recipe v1 can follow" : "not a block v1 gathers (no recipe either)";
    }
}
