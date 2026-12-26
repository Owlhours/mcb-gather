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
 * order, with which tools and stations. Plain Java, no game: the adapter gives it the game's recipes, the natural and
 * mob sources ({@link Sources}) and the furnace fuels.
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
 *       stations are kept, not used up; a station already standing near the player counts as had. A tool the goal
 *       names is used for the rest of the goal, not made twice.</li>
 *   <li>Obsidian is made: a bucket of water on a lava pool, mined with a diamond pickaxe ({@link Step.Fill},
 *       {@link Step.Obsidian}). A goal with obsidian to get is put in the order that makes the fewest trips, see
 *       {@link #plan}.</li>
 *   <li>A tool the drop does not need is made only when break speeds are given ({@link #digSpeeds}) and the ticks it
 *       saves on the whole plan are clearly more than the ticks it costs: a stone pickaxe before 900 cobblestone. With
 *       {@link #spareTools} the materials for the tools a dig wears out are got before it.</li>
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
    public static final String OBSIDIAN = "obsidian", WATER_BUCKET = "water_bucket";
    private static final String BUCKET = "bucket", DIAMOND = "diamond";
    /** Filling a bucket: no recipe of the game's, but planned as one (the empty bucket is used up). */
    private static final Recipe FILL = Recipe.craft("fill", true, WATER_BUCKET, 1, List.of(List.of(BUCKET)));
    private static final String NO_WAY = "no way to get ";
    private static final List<String> TOOLS = List.of("_pickaxe", "_axe", "_shovel", "_hoe", "_sword", "_spear", "bow", "fishing_rod");

    private final Map<String, List<Recipe>> byOutput = new HashMap<>();
    private final Map<String, Source> sources;
    /** What a trip to the Nether can bring; empty when it may not go there. */
    private final Map<String, Source> nether;
    /** A lit portal standing near the player, as a station. */
    public static final String PORTAL = "nether_portal";
    /** On top of every item from there: the overworld's way, where there is one, is taken however long it is. */
    private static final double TRIP_COST = 2000;
    /** Used up by building the portal and closing in its far side, and carried on every trip (paths, lava). */
    public static final int PORTAL_OBSIDIAN = 10, PORTAL_COBBLESTONE = 224, TRIP_COBBLESTONE = 64;
    private static final String IGNITER = "flint_and_steel", COBBLESTONE = "cobblestone";
    private final Map<String, Integer> fuelTicks;
    /** Tools (the water bucket too) and stations: not used up by what they are for, never burnt as fuel. */
    private final Set<String> kept = new HashSet<>();

    /** Per plan: blocks the executor has seen near the player (null = don't know: everything counts as near). */
    private Set<String> seen;

    /**
     * How long blocks take to break, by tool; null (the default) = not known: a tool is made only where the drop needs one.
     * When known, a faster tool is made before a dig that it pays for (see {@link #plan}).
     */
    public DigSpeeds digSpeeds;
    /**
     * With {@link #digSpeeds}: the plan's digging is counted against what its tools still break, and what the tools it wears out on top are made of
     * (sticks, planks for a table, for an axe its cobblestone) is got before the dig, not when the last one breaks far from the trees.
     */
    public boolean spareTools;
    /** Per plan: how many blocks the carried tools still break, tool -> all of that kind together; a kind left out counts as new. */
    public Map<String, Integer> usesLeft = Map.of();

    /**
     * The most furnaces one smelt is shared over: 1 as long as the executor fills a single one. With more, a big smelt gets more furnaces made (as many
     * as save more time than they cost, {@link #worth}), and a step is as much as they hold ({@link Step.Smelt#loads}).
     */
    public int maxFurnaces = 1;
    /** How many furnaces stand near the player now, for the next plan; only looked at with {@link #maxFurnaces} over 1. */
    public int furnacesNear;
    /** What one more furnace costs in time (8 cobblestone, a craft, putting it down, filling and emptying it): about half a minute. */
    static final int FURNACE_COST = 600;

    /** The furnaces worth using for {@code n} items: the k-th saves {@code n * 200 / (k * (k - 1))} ticks, so long as that is more than it costs. */
    static int worth(int n, int most) {
        int k = 1;
        while (k < most && (long) n * 200 >= (long) FURNACE_COST * k * (k + 1)) k++;
        return k;
    }

    /**
     * @param recipes   the game's recipes (crafting and furnace)
     * @param sources   item -> where it is broken out of the world
     * @param fuelTicks item -> how many ticks it burns in a furnace
     */
    public Planner(List<Recipe> recipes, Map<String, Source> sources, Map<String, Integer> fuelTicks) { this(recipes, sources, Map.of(), fuelTicks); }

    /** @param nether item -> where it is broken in the Nether; empty = the plans never go there */
    public Planner(List<Recipe> recipes, Map<String, Source> sources, Map<String, Source> nether, Map<String, Integer> fuelTicks) {
        Map<String, Source> only = new LinkedHashMap<>(nether);
        only.keySet().removeAll(sources.keySet());
        this.nether = only;
        for (Recipe r : recipes) byOutput.computeIfAbsent(r.output(), k -> new ArrayList<>()).add(r);
        byOutput.computeIfAbsent(WATER_BUCKET, k -> new ArrayList<>()).add(FILL);
        this.sources = sources;
        this.fuelTicks = fuelTicks;
        for (Source s : sources.values()) kept.addAll(s.tools());
        // (the game's fuels include wooden tools of every kind, not only the pickaxes a source asks for)
        for (String f : fuelTicks.keySet()) for (String t : TOOLS) if (f.endsWith(t)) kept.add(f);
        if (!only.isEmpty()) kept.add(IGNITER);
        kept.add(TABLE);
        kept.add(FURNACE);
        kept.add(WATER_BUCKET);
    }

    public Map<String, Source> sources() { return sources; }

    /** Items whose mob source a run gave up on, and why ({@link #without}). */
    private final Map<String, String> gaveUp = new HashMap<>();

    /** This planner without the source of {@code item}: the run looked and found none. The rest is planned as before. */
    public Planner without(String item, String why) {
        List<Recipe> all = new ArrayList<>();
        byOutput.values().forEach(all::addAll);
        Map<String, Source> rest = new LinkedHashMap<>(sources);
        rest.remove(item);
        all.remove(FILL);   // (the constructor adds it)
        all.removeIf(r -> r.output().equals(item));   // (no sheep: white wool would be made from string, 40 cobwebs for ten, and the search goes on in the mineshafts)
        Planner p = new Planner(all, rest, nether, fuelTicks);
        p.gaveUp.putAll(gaveUp);
        p.gaveUp.put(item, why);
        return p;
    }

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
                        // (a stripped log is for the build: it does not become fuel because it can now be had)
                        if (r.station() == Recipe.Station.STRIP) continue;
                        if (r.slots().stream().allMatch(slot -> slot.stream().anyMatch(burnable::contains))) { burnable.add(e.getKey()); more = true; break; }
                    }
                }
            }
        }
        return burnable.contains(item);
    }

    /** A recipe's slots, equal ones together: how many of each (looked up here, as {@link Draft#madeFromHand} asks thousands of times a plan). */
    private Map<List<String>, Integer> slots(Recipe r) {
        return slots.computeIfAbsent(r, k -> {
            Map<List<String>, Integer> m = new LinkedHashMap<>();
            for (List<String> s : r.slots()) m.merge(s, 1, Integer::sum);
            return m;
        });
    }

    private final Map<Recipe, Map<List<String>, Integer>> slots = new java.util.IdentityHashMap<>();

    /** What is burnt at all, in the fuels' order (not worked out again for every furnace load), and those of them sawn from one item by hand (planks). */
    private List<Map.Entry<String, Integer>> fuels, sawn;

    private List<Map.Entry<String, Integer>> fuels() {
        if (fuels == null) {
            fuels = new ArrayList<>();
            sawn = new ArrayList<>();
            for (var e : fuelTicks.entrySet()) {
                if (kept.contains(e.getKey()) || e.getValue() < 100 || !burns(e.getKey())) continue;
                fuels.add(e);
                if (byOutput.getOrDefault(e.getKey(), List.of()).stream().anyMatch(r -> r.station() == Recipe.Station.HAND && r.slots().size() == 1)) sawn.add(e);
            }
        }
        return fuels;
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
        chains.clear();
        fuelPerTick = INF;
        for (int round = 0; round < 64; round++) {
            boolean changed = false;
            for (Source src : sources.values()) {
                double c = gatherCost(src);
                if (c < costs.getOrDefault(src.item(), INF)) { costs.put(src.item(), c); changed = true; }
            }
            for (Source src : nether.values()) {
                if (tripCost() == INF) break;
                double c = src.cost() + tripCost();
                if (c < costs.getOrDefault(src.item(), INF)) { costs.put(src.item(), c); changed = true; }
            }
            for (var e : byOutput.entrySet()) {
                for (Recipe r : e.getValue()) {
                    double c = recipeCost(r);
                    if (c < costs.getOrDefault(e.getKey(), INF) - 1e-9) { costs.put(e.getKey(), c); changed = true; }
                }
            }
            double f = INF;
            for (var e : fuels()) {
                f = Math.min(f, costs.getOrDefault(e.getKey(), INF) / e.getValue());
            }
            if (f < fuelPerTick - 1e-12) { fuelPerTick = f; changed = true; }
            if (!changed) break;
        }
    }

    private boolean portalNear;

    /** What an item from the Nether costs on top of digging it; {@link #INF} without a way to a portal. */
    private double tripCost() {
        for (String i : portalNear ? List.of(IGNITER, COBBLESTONE) : List.of(OBSIDIAN, IGNITER, COBBLESTONE)) if (!carriedForTrip.contains(i) && costs.getOrDefault(i, INF) == INF) return INF;
        return TRIP_COST;
    }

    /** What of a trip's kit is carried or stored already, enough of it. */
    private final Set<String> carriedForTrip = new HashSet<>();

    /** The effort for one item, four times as much when none of its blocks is seen near. */
    private double reach(Source src) {
        double c = src.cost();
        if (seen != null && src.entity() == null) {   // (seen is blocks: it says nothing about mobs)
            boolean near = false;
            for (String b : src.blocks()) if (seen.contains(b)) { near = true; break; }
            if (!near) c *= 4;
        }
        return c;
    }

    private double gatherCost(Source src) {
        double c = reach(src);
        if (!src.tools().isEmpty()) {
            double tool = INF;
            for (String t : src.tools()) if (!madeFrom(t, src.item())) tool = Math.min(tool, costs.getOrDefault(t, INF));
            if (tool == INF) return INF;
            c += tool * 0.05;   // a tool is made once and used for many blocks
        }
        if (src.item().equals(OBSIDIAN)) c += costs.getOrDefault(WATER_BUCKET, INF) * 0.05;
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
        if (r.station() == Recipe.Station.STRIP) {
            double axe = optionCost(Stripping.AXES);
            return axe == INF ? INF : sum + Stripping.COST + axe * 0.05;   // (the axe is made once and used for many)
        }
        if (r.station() == Recipe.Station.FURNACE) {
            if (fuelPerTick == INF) return INF;
            return sum + 2 + fuelPerTick * r.ticks();
        }
        if (r.station() == Recipe.Station.WATER) {
            double pick = optionCost(Concrete.PICKAXES);
            return pick == INF ? INF : sum + 2 + pick * 0.05;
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
    Chain chain(String item) {
        if (chains.containsKey(item)) return chains.get(item);
        Chain c = chain(item, 0);
        chains.put(item, c);
        return c;
    }

    /** The chains worked out so far at the present costs. */
    private final Map<String, Chain> chains = new HashMap<>();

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
        /** Furnaces standing by, or put down by the steps so far. */
        int furnaces;
        final Map<String, Integer> inv;
        /** What storage still holds (after this plan's takes). */
        final Map<String, Integer> store;
        /** What this plan takes from storage, in the order first needed. */
        final Map<String, Integer> took = new LinkedHashMap<>();
        final List<Step> steps = new ArrayList<>();
        final Set<Recipe.Station> stationReady = new HashSet<>();
        /** The goal's items already got and set aside: nothing may use them up, but its tools may be used. */
        final Map<String, Integer> aside = new HashMap<>();
        /** The goal has obsidian (see {@link #plan}): any log joins any log, whichever kind is listed first. */
        boolean kit;
        /** The goal's own tools do for the work too: in plans with a portal. Ordinary plans make one of their own, as before. */
        boolean lend() { return kit || !nether.isEmpty(); }
        /** The tools being made, one for another: none is the way to its own parts (copper near, stone far: a copper pickaxe). */
        final Set<String> makingTools = new HashSet<>();
        /** Gathers join an earlier one of the same item only from this step on. */
        int joinFrom;
        /** Item -> the steps before this one are not its big dig: they came before the faster tool made for it. */
        final Map<String, Integer> digFrom = new HashMap<>();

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

        /** The goal items still waiting for their turn ({@link #waits}) and their raw items: used up only where nothing else is there. */
        final Set<String> goals = new HashSet<>();

        void waiting(Set<String> items) {
            goals.clear();
            for (String i : items) if (waits(i)) { goals.add(i); if (chain(i) != null) goals.add(chain(i).raw()); }
        }

        boolean goals(String item) { return !goals.isEmpty() && (goals.contains(item) || chain(item) != null && goals.contains(chain(item).raw())); }

        /** {@code options} with those a waiting goal item is not made of first. */
        List<String> spareFirst(List<String> options) {
            if (goals.isEmpty() || options.size() < 2) return options;
            List<String> out = new ArrayList<>(options);
            out.sort((a, b) -> Boolean.compare(goals(a), goals(b)));
            return out;
        }

        /** Sets up to n of {@code item} aside for the goal, carried or stored; returns how many are still to be got. */
        int setAside(String item, int n) {
            n -= take(item, n);
            return n - take(item, fromStore(item, n));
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
            List<String> spare = spareFirst(options);
            for (String o : spare) {
                int t = use(o, open ? Math.min(n, free(o)) : n, used);
                if (!open) reserved.computeIfPresent(o, (k, r) -> r > t ? r - t : null);
                n -= t;
                if (n == 0) return;
            }
            for (String o : spare) {
                int t = use(o, fromStore(o, open ? Math.min(n, free(o)) : n), used);
                if (!open) reserved.computeIfPresent(o, (k, r) -> r > t ? r - t : null);
                n -= t;
                if (n == 0) return;
            }
            String best = null;
            double bc = INF;
            for (String o : spare) if ((!open || cost(o) < INF) && madeFromHand(o, n) != null) { obtain(o, n, depth); use(o, n, used); return; }
            // no one kind makes them all, but together they do: an oak and a birch log are the 8 planks of a chest
            if (options.size() > 1) {
                Map<String, Integer> each = new LinkedHashMap<>();
                int left = n;
                for (String o : spare) {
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
            if (options.size() > 1) for (String o : spare) {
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
            Source far = src == null ? nether.get(item) : null;
            double bc = best != null ? 0 : src != null ? gatherCost(src) : far != null && tripCost() < INF ? far.cost() + tripCost() : INF;
            if (best == null) {
                for (Recipe r : byOutput.getOrDefault(item, List.of())) {
                    double c = recipeCost(r);
                    if (c < bc) { bc = c; best = r; }
                }
            }
            if (bc == INF && (best = fromHand(item, n)) == null) throw new IllegalStateException(NO_WAY + item);
            if (best == null && far != null) {
                trip(far, n, depth);
                add(item, n);
                return;
            }
            if (best == null) {
                if (item.equals(OBSIDIAN)) {
                    // (the pickaxe first: the diamonds are the long way round, the water is fetched when it is wanted)
                    hold(src.tools(), item, n, depth + 1);
                    hold(List.of(WATER_BUCKET), item, n, depth + 1);
                    steps.add(new Step.Obsidian(n));
                    add(item, n);
                    return;
                }
                if (!src.tools().isEmpty()) hold(src.tools(), item, n, depth + 1);
                if (Sources.web(src)) hold(Sources.WAY, item, n, depth + 1);
                gather(src, n);
                add(item, n);
                return;
            }
            if (best.station() == Recipe.Station.STRIP) {
                // the logs first (they are set aside: the axe's planks are made of others), then the axe
                need(best.slots().get(0), n, depth + 1, new LinkedHashMap<>());
                hold(Stripping.AXES, item, 2 * n, depth + 1);   // (a strip and a break each wear it)
                steps.add(new Step.Strip(best, n));
                add(item, n);
                return;
            }
            if (best.station() == Recipe.Station.FURNACE) {
                station(Recipe.Station.FURNACE, depth + 1);
                int k = furnaces(n, depth);
                Map<String, Integer> used = new LinkedHashMap<>();
                need(best.slots().get(0), n, depth + 1, used);
                // a furnace takes 64 at a time: with more in one step, the fuel for the rest goes in as well and what is left of it stays there.
                // And one kind at a time (sand, then red sand)
                for (var e : used.entrySet()) for (int left = e.getValue(), m; left > 0; left -= m) {
                    m = k == 1 ? Math.min(64, left) : step(best, left, k);
                    load(best, e.getKey(), m, k, depth);
                }
                add(item, n);
                return;
            }
            if (best.station() == Recipe.Station.WATER) {
                hold(Concrete.PICKAXES, item, n, depth + 1);
                Map<String, Integer> used = new LinkedHashMap<>();
                need(best.slots().get(0), n, depth + 1, used);
                steps.add(new Step.Harden(best, n, used));
                add(item, n);
                return;
            }
            if (best.station() == Recipe.Station.TABLE) station(Recipe.Station.TABLE, depth + 1);
            if (best.station() == Recipe.Station.CARVE) hold(Sources.SHEARS, item, n, depth + 1, 1);   // (first: the pumpkins are cut where they are gathered)
            int times = (n + best.count() - 1) / best.count();
            // identical slots together (a pickaxe's three planks are one need of 3)
            Map<List<String>, Integer> slots = new LinkedHashMap<>();
            for (List<String> s : best.slots()) slots.merge(s, times, Integer::sum);
            Map<String, Integer> used = new LinkedHashMap<>();
            // what can't be got first: getting the others may use it up (a hanging sign's stripped logs, sawn to planks for its chains' furnace)
            for (var e : slots.entrySet()) if (optionCost(e.getKey()) == INF) need(e.getKey(), e.getValue(), depth + 1, used);
            for (var e : slots.entrySet()) if (optionCost(e.getKey()) < INF) need(e.getKey(), e.getValue(), depth + 1, used);
            steps.add(best == FILL ? new Step.Fill(best.output(), times) : new Step.Craft(best, times, used));
            add(item, times * best.count());
        }

        /** How many furnaces {@code n} items are smelted in: those there and carried, and more made for a big smelt. The first is there. */
        private int furnaces(int n, int depth) {
            if (maxFurnaces <= 1 || sparing) return 1;
            // never more than get 8 items each (heaped): another would be made and not filled
            int more = Math.min(Math.min(maxFurnaces, (n + 7) / 8), Math.max(worth(n, maxFurnaces), furnaces + has(FURNACE))) - furnaces;
            if (more > 0) {
                if (has(FURNACE) < more) fromStore(FURNACE, more - has(FURNACE));
                if (has(FURNACE) < more && cost(FURNACE) < INF && !making.contains(FURNACE)) obtain(FURNACE, more - has(FURNACE), depth + 1);
                furnaces += take(FURNACE, more);
            }
            return Math.min(maxFurnaces, furnaces);
        }

        /** One load of {@code k} furnaces, at most a stack each: its fuel, and the smelt (the input is had). */
        private void load(Recipe best, String input, int n, int in, int depth) {
            // fuel: one kind (the furnace's slot holds one), carried first (the cheapest per tick), else the cheapest to get
            in = heaped(n, in);
            String fuel = null;
            double fc = INF;
            for (var e : fuels()) {
                String f = e.getKey();
                List<Step.Smelt.Load> loads = Step.Smelt.share(n, best.ticks(), e.getValue(), in);
                if (fits(loads) && free(f) >= fuel(loads)) {   // (its slot takes 64 too: 64 to smelt on sticks would stop half way)
                    double c = cost(f) / e.getValue() - (goals(f) ? 1e5 : 1e6);   // carried wins, first what the goal does not wait for
                    if (c < fc) { fc = c; fuel = f; }
                }
            }
            // a waiting goal item's logs: the planks of other logs instead, where these do
            if (fuel != null && goals(fuel)) for (var e : sawn) {
                String f = e.getKey();
                List<Step.Smelt.Load> loads = Step.Smelt.share(n, best.ticks(), e.getValue(), in);
                int units = fuel(loads);
                if (goals(f) || !fits(loads)) continue;
                Recipe r = madeFromHand(f, units - Math.min(units, free(f)));
                if (r != null && r.station() == Recipe.Station.HAND && r.slots().size() == 1 && r.count() > 1) { fuel = f; break; }
            }
            // logs burn no longer than one of the four planks they make: sawn up first
            if (fuel != null) for (var e : sawn) {
                String f = e.getKey(), log = fuel;
                List<Step.Smelt.Load> loads = Step.Smelt.share(n, best.ticks(), e.getValue(), in);
                int units = fuel(loads);
                if (!fits(loads)) continue;
                Recipe r = madeFromHand(f, units - Math.min(units, free(f)));
                if (r == null || r.station() != Recipe.Station.HAND || r.slots().size() != 1 || !r.slots().get(0).contains(log)) continue;
                if (r.count() * e.getValue() > fuelTicks.get(log)) { fuel = f; break; }
            }
            // each furnace needs fuel of its own: one block of coal for two of them is taken apart, before any wood is fetched
            if (fuel == null && in > 1) for (var e : fuelTicks.entrySet()) {
                String f = e.getKey();
                if (kept.contains(f) || !burns(f) || e.getValue() < 100) continue;
                List<Step.Smelt.Load> loads = Step.Smelt.share(n, best.ticks(), e.getValue(), in);
                Recipe r = fits(loads) ? madeFromHand(f, fuel(loads) - Math.min(fuel(loads), free(f))) : null;
                if (r != null && r.station() == Recipe.Station.HAND) { fuel = f; break; }
            }
            List<String> fuels = null;
            if (fuel == null) {
                for (var e : fuels()) {
                    String f = e.getKey();
                    if (!fits(Step.Smelt.share(n, best.ticks(), e.getValue(), in))) continue;
                    double c = cost(f) / e.getValue();
                    if (c < fc) { fc = c; fuel = f; }
                }
                Chain fch = fuel == null ? null : chain(fuel);
                if (fch != null) {
                    // to be got: the fuels that burn as long and come the same way are choices too (any planks)
                    fuels = new ArrayList<>();
                    fuels.add(fuel);
                    for (var e : fuels()) {
                        String f = e.getKey();
                        if (f.equals(fuel) || !e.getValue().equals(fuelTicks.get(fuel))) continue;
                        Chain ch = chain(f);
                        if (ch != null && Math.abs(ch.per() - fch.per()) < 1e-9) fuels.add(f);
                    }
                }
            }
            if (fuel == null) throw new IllegalStateException("no fuel");
            List<Step.Smelt.Load> loads = Step.Smelt.share(n, best.ticks(), fuelTicks.get(fuel), in);
            int units = fuel(loads);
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
                    if (there == units && !goals(f)) there++;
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
            steps.add(new Step.Smelt(best, n, fuel, units, Map.of(input, n), loads));
        }

        /** Of {@code k} furnaces those {@code n} items go into: not all of them for a handful. */
        private static int heaped(int n, int k) { return Math.max((n + 63) / 64, Math.min(k, (n + 7) / 8)); }

        /**
         * How many of {@code left} items go into {@code k} furnaces at once: as many as they hold, but fewer (whole stacks) when one kind of the
         * fuel carried is enough for those only. 8 coal and 90 planks for 190 stone are two steps, not more wood.
         */
        private int step(Recipe best, int left, int k) {
            int all = Math.min(64 * k, left);
            for (int n = all; n > 0; n = (n - 1) / 64 * 64) for (var e : fuelTicks.entrySet()) {
                if (kept.contains(e.getKey()) || !burns(e.getKey()) || e.getValue() < 100) continue;
                List<Step.Smelt.Load> loads = Step.Smelt.share(n, best.ticks(), e.getValue(), heaped(n, k));
                if (fits(loads) && free(e.getKey()) >= fuel(loads)) return n;
            }
            return all;
        }

        private static int fuel(List<Step.Smelt.Load> loads) {
            int n = 0;
            for (Step.Smelt.Load l : loads) n += l.fuel();
            return n;
        }

        private static boolean fits(List<Step.Smelt.Load> loads) { return loads.stream().allMatch(l -> l.items() <= 64 && l.fuel() <= 64); }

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
                boolean ok = true;
                Map<String, Integer> used = new HashMap<>();
                for (var e : slots(r).entrySet()) {
                    int left = times * e.getValue();
                    for (String o : e.getKey()) {
                        int avail = (open ? free(o) : has(o) + stored(o)) - used.getOrDefault(o, 0);
                        int t = Math.min(avail, left);
                        if (t <= 0) continue;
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

        /**
         * Getting n of {@code item} the cheapest way digs something that takes one of {@code tools}, as there is not enough of it: such a tool
         * is no way to the first of them (a copper pickaxe for iron: its copper takes a stone pickaxe, and that gets the iron as well).
         */
        private boolean takesOneOf(String item, int n, List<String> tools, Set<String> on) {
            if (!on.add(item)) return false;
            Source src = sources.get(item);
            double bc = src == null ? INF : gatherCost(src);
            Recipe best = null;
            for (Recipe r : byOutput.getOrDefault(item, List.of())) {
                double c = recipeCost(r);
                if (c < bc) { bc = c; best = r; }
            }
            if (best == null) return src != null && !src.tools().isEmpty() && tools.containsAll(src.tools());
            int times = (n + best.count() - 1) / best.count();
            Map<List<String>, Integer> slots = new LinkedHashMap<>();
            for (List<String> sl : best.slots()) slots.merge(sl, times, Integer::sum);
            for (var e : slots.entrySet()) {
                String o = null;
                if (e.getKey().stream().anyMatch(x -> has(x) + stored(x) >= e.getValue())) continue;
                for (String x : e.getKey()) if (o == null || cost(x) < cost(o)) o = x;
                if (takesOneOf(o, e.getValue(), tools, on)) return true;
            }
            return false;
        }

        /** One of {@code tools} carried (kept, not used up). */
        void hold(List<String> tools, String forItem, int n, int depth) { hold(tools, forItem, n, depth, Sources.DEEP.contains(forItem) ? 2 : 1); }

        /** {@code made}: how many to make (or take from storage) when none is carried. */
        void hold(List<String> tools, String forItem, int n, int depth, int made) {
            // (0.9.9) a wooden tool lasts 59 blocks: a step of more than 45 wants a second one (some runs
            // ran a pickaxe out on 56 cobblestone and dug the way out by hand, 7.5 s a block)
            int want = n > 45 || longDig ? 2 : 1;
            if (want == 1) for (String t : tools) if (t.startsWith("wooden_")) oneWooden = true;
            for (String t : tools) {
                int c = has(t) + aside.getOrDefault(t, 0);
                if (c >= want || c > 0 && !t.startsWith("wooden_")) return;
            }
            // (a silk touch tool will do where the block drops the same with it: obsidian; not for cobblestone)
            Source from = sources.get(forItem);
            if (from != null && Sources.sameWithSilk(from)) for (String t : tools) if (has(Sources.SILK + t) > 0) return;
            for (String t : tools) if (stored(t) > 0) { fromStore(t, made); return; }
            String best = null;
            double bc = INF;
            for (String t : tools) {
                if (madeFrom(t, forItem) || makingTools.contains(t)) continue;   // a stone pickaxe is no way to the first cobblestone
                double c = cost(t);
                if (c < bc && !takesOneOf(t, 1, tools, new HashSet<>())) { bc = c; best = t; }
            }
            if (best == null) throw new IllegalStateException("no tool among " + tools);
            // (deep ores) none carried: two, as breaking the only one far below the surface means the climb and back
            makingTools.add(best);
            try {
                obtain(best, best.startsWith("wooden_") ? Math.max(1, want - has(best) - aside.getOrDefault(best, 0)) : made, depth);
            } finally {
                makingTools.remove(best);
            }
        }

        /** What obsidian needs of iron, first of all: the bucket, and the pickaxe for the diamonds if its 3 are still to be got. */
        void ironForObsidian() {
            if (has(WATER_BUCKET) + aside.getOrDefault(WATER_BUCKET, 0) + stored(WATER_BUCKET) + has(BUCKET) + stored(BUCKET) == 0) obtain(BUCKET, 1, 1);
            for (String t : sources.get(OBSIDIAN).tools()) if (has(t) + aside.getOrDefault(t, 0) + stored(t) + has(Sources.SILK + t) > 0) return;
            Source dia = sources.get(DIAMOND);
            if (dia != null && has(DIAMOND) + stored(DIAMOND) < 3 && !dia.tools().isEmpty()) hold(dia.tools(), DIAMOND, 3, 1);
        }

        /** Runs a part of the plan; when the expansion can't follow a way the costs promised, all of it is undone and the reason given. */
        String attempt(Runnable part) {
            Map<String, Integer> inv0 = new HashMap<>(inv), reserved0 = new HashMap<>(reserved), store0 = new HashMap<>(store), took0 = new LinkedHashMap<>(took);
            // (the steps as they were: an earlier gather may have been raised for it; and no station it was to make)
            List<Step> steps0 = new ArrayList<>(steps);
            Set<Recipe.Station> ready0 = new HashSet<>(stationReady);
            int furnaces0 = furnaces;
            try {
                part.run();
                return null;
            } catch (IllegalStateException x) {
                inv.clear();
                inv.putAll(inv0);
                reserved.clear();
                reserved.putAll(reserved0);
                store.clear();
                store.putAll(store0);
                took.clear();
                took.putAll(took0);
                steps.clear();
                steps.addAll(steps0);
                furnaces = furnaces0;
                stationReady.clear();
                stationReady.addAll(ready0);
                return String.valueOf(x.getMessage());
            }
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
            if (s == Recipe.Station.FURNACE) furnaces = 1;
        }

        /**
         * Everything from the Nether in one trip, where the first of it is wanted. What it needs is got before: a
         * pickaxe (it will do for everything there), flint and steel, cobblestone, and the obsidian if there is no portal.
         */
        void trip(Source src, int n, int depth) {
            for (int i = 0; i < steps.size(); i++) if (steps.get(i) instanceof Step.Trip t) { steps.set(i, t.with(src, n)); return; }
            boolean build = !portalNear;
            if (build && has(OBSIDIAN) + stored(OBSIDIAN) < PORTAL_OBSIDIAN) attempt(this::ironForObsidian);
            if (build) need(List.of(OBSIDIAN), PORTAL_OBSIDIAN, depth + 1, new HashMap<>());
            hold(List.of(IGNITER), src.item(), 1, depth + 1);
            hold(sources.get(COBBLESTONE).tools(), src.item(), 1, depth + 1);
            need(List.of(COBBLESTONE), build ? PORTAL_COBBLESTONE : TRIP_COBBLESTONE, depth + 1, new HashMap<>());
            steps.add(new Step.Trip(Map.of(src.item(), n), Map.of(src.item(), src), build));
        }

        void gather(Source src, int n) {
            if (src.entity() != null) {
                hunt(src, n);
                return;
            }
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
            for (int i = Math.max(joinFrom, digFrom.getOrDefault(src.item(), 0)); i < steps.size(); i++) {
                // the same item gathered once for everything (its tool is had by then: it came before the first)
                if (steps.get(i) instanceof Step.Gather g && (g.item().equals(src.item()) && g.anyOf().equals(any)
                    || kit && Set.copyOf(g.anyOf()).equals(Set.copyOf(any)))) {
                    steps.set(i, g.withCount(g.count() + n));
                    return;
                }
            }
            steps.add(new Step.Gather(src.item(), n, from, any));
        }

        /** Gets the {@code tools} before anything else; what they are for is then dug in steps of its own, after them. */
        void toolsFirst(List<Tool> tools, Map<List<String>, Integer> spares) {
            // what is dug for them comes in one go: 3 cobblestone, a pickaxe made down there, and off again for the shovel's 1 is a way for each
            Map<List<String>, Integer> raw = new LinkedHashMap<>();
            for (Tool t : tools) {
                Recipe r = madeFromHand(t.item(), t.count()) == null && stored(t.item()) < t.count() ? rawRecipe(t.item()) : null;
                if (r != null) slots(r).forEach((o, n) -> { if (dug(o)) raw.merge(o, n * t.count(), Integer::sum); });
            }
            spares.forEach((o, n) -> { if (dug(o)) raw.merge(o, n, Integer::sum); });
            raw.forEach((o, n) -> {
                Map<String, Integer> got = new LinkedHashMap<>();
                need(o, n, 0, got);
                got.forEach(this::add);
            });
            for (Tool t : tools) {
                obtain(t.item(), t.count(), 0);
                for (Source s : sources.values()) if (digSpeeds.ticks(s, t.item()) < digSpeeds.ticks(s, DigSpeeds.HAND)) digFrom.put(s.item(), steps.size());
            }
        }

        /** As {@link #gather}, from a mob: one step per item for everything. */
        void hunt(Source src, int n) {
            for (int i = 0; i < steps.size(); i++) {
                if (steps.get(i) instanceof Step.Hunt h && h.item().equals(src.item())) {
                    steps.set(i, new Step.Hunt(h.item(), h.count() + n, h.entity(), h.tool()));
                    return;
                }
            }
            steps.add(new Step.Hunt(src.item(), n, src.entity(), src.tools().get(0)));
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
     *
     * <p>A goal with obsidian (a portal's kit) is not planned in the goal's order: the iron comes first, all
     * smelted at one furnace (bucket, iron pickaxe), then the goal's other items, the obsidian, the tools the goal
     * names (had by then), and last what a pickaxe digs that pickaxes are made from (cobblestone): 192 of it wear out
     * three wooden pickaxes (59 blocks each) with a way back to the trees for each, or an eighth of the diamond one. That
     * last kind is not set aside first either, or the stone pickaxe's 3 would be gathered again every round until the
     * goal's 192 were full.
     */
    public Plan plan(Map<String, Integer> goal, Map<String, Integer> have, Map<String, Integer> stored, Set<String> stationsNear, Set<String> seenBlocks) {
        seen = seenBlocks;
        portalNear = stationsNear.contains(PORTAL);
        carriedForTrip.clear();
        for (var e : Map.of(OBSIDIAN, PORTAL_OBSIDIAN, IGNITER, 1, COBBLESTONE, portalNear ? TRIP_COBBLESTONE : PORTAL_COBBLESTONE).entrySet())
            if (have.getOrDefault(e.getKey(), 0) + stored.getOrDefault(e.getKey(), 0) >= e.getValue()) carriedForTrip.add(e.getKey());
        computeCosts();
        // (a portal's kit and trips to the Nether have an order of their own, and the goal's tools do for the work)
        faster = digSpeeds != null && nether.isEmpty() && !(goal.containsKey(OBSIDIAN) && cost(OBSIDIAN) < INF);
        Plan plan = draft(goal, have, stored, stationsNear, List.of(), Map.of());
        if (!faster) return plan;
        chosen = List.of();
        plan = withFasterTools(plan, goal, have, stored, stationsNear);
        return spareTools ? withSpares(plan, goal, have, stored, stationsNear) : plan;
    }

    // ----------------------------------------------------------------------------------------------- faster tools

    /** {@code count} more of a tool the plan could do without, got before anything else. */
    record Tool(String item, int count) { }

    /**
     * What a plan costs besides breaking blocks, in ticks, from 1163 recorded runs : getting to a block took 20 for
     * dirt, 20 to 30 for stone, 40 for a log, so about 20 for each unit of {@link Source#cost()}; a stone pickaxe with
     * its sticks about 5 s, so 40 for each step.
     */
    private static final int REACH = 20, STEP = 40;
    /** Going somewhere else: to another kind of block than the last one, or to storage (a guess: 10 s). */
    private static final int GO = 200;
    /**
     * A tool is made when it saves clearly more than it costs: half as much again, and 30 s at least. (It was 10 s. A short dig for a tool's stone,
     * or a shovel for 32 dirt, is one more way into a hole the bot does not get out of: two places of 756 were lost for certain for that.)
     */
    private static final double CLEARLY = 1.5;
    static final int WORTH = 600;
    /**
     * No spare is made for speed when more than this many tools would be carried: a pickaxe, an axe and a shovel, the wooden
     * pickaxe that the first cobblestone takes, and one spare. The rest of a very large dig gets its tools when these are worn out.
     * One tool faster than all there are for a dig is no spare: it is made whatever is carried ({@link #isNew}).
     */
    private static final int MOST_TOOLS = 5;

    /** {@code count} more of a tool to try, and about the most ticks they can take off the plan: there from the start, for nothing. */
    private record Try(String tool, int count, double most) { }

    /**
     * {@code plan}, or the plan that first gets the tools that pay for themselves. Each tool is tried by planning with
     * it: what it costs is what the longer plan takes when the tool is not used, what it saves is what using it then
     * takes off, so wood, a table or a wooden pickaxe the plan needs anyway cost nothing, whatever is dug. The best one is
     * kept and another tried on top of it. Those that could save most are tried first, and none that can't beat the best so
     * far (each try is a whole plan, made between two ticks of the client). The next round weighs it all again: what is
     * already had for the tool makes it cheaper.
     */
    private Plan withFasterTools(Plan plan, Map<String, Integer> goal, Map<String, Integer> have, Map<String, Integer> stored, Set<String> near) {
        List<Tool> tools = List.of();
        while (true) {
            double before = ticks(plan, have, null, null), gain = 0;
            Plan best = null;
            List<Tool> bestTools = null;
            for (Try t : worthTrying(plan, goal, have, stored, tools, before)) {
                if (t.most() <= gain) break;
                List<Tool> with = more(tools, t);
                int first = isNew(t.tool(), plan, have, tools) ? 1 : 0;
                Plan p;
                try {
                    p = draft(goal, have, stored, near, with, Map.of());
                    int over = toolsCarried(p, have) - MOST_TOOLS, fewer = Math.max(first, t.count() - over);
                    if (over > 0 && fewer == 0) continue;
                    if (over > 0 && fewer < t.count()) {   // (the plan makes tools of its own besides: fewer of these)
                        t = new Try(t.tool(), fewer, t.most());
                        with = more(tools, t);
                        p = draft(goal, have, stored, near, with, Map.of());
                    }
                } catch (IllegalStateException x) { continue; }   // no way to the tool
                if (t.count() > first && toolsCarried(p, have) > MOST_TOOLS || !p.cannot().keySet().equals(plan.cannot().keySet())) continue;
                double unused = ticks(p, have, t, null), cost = unused - before, saved = unused - ticks(p, have, null, null);
                if (saved < CLEARLY * cost || saved - cost < WORTH || saved - cost <= gain) continue;
                gain = saved - cost;
                best = p;
                bestTools = with;
            }
            if (best == null) return plan;
            plan = best;
            chosen = tools = bestTools;
        }
    }

    /** Per plan: the faster tools it was made with. */
    private List<Tool> chosen = List.of();

    /** Digging that no plan knows of (the way to a block, a block that falls): a tenth on top. */
    private static final double WEAR = 1.1;
    /** So many tools are made at one table, about: with those carried they are {@link #MOST_TOOLS}. For the next ones it is far behind. */
    private static final int PER_TABLE = 3;

    /** Of each material for spares so much is carried at most: 64 sticks are 32 pickaxes, 4,000 blocks. */
    private static final int MOST_MATERIAL = 64;

    /** {@code plan}, or the same with the materials for the tools it wears out and does not make ({@link #spares}) got first. */
    private Plan withSpares(Plan plan, Map<String, Integer> goal, Map<String, Integer> have, Map<String, Integer> stored, Set<String> near) {
        Map<List<String>, Integer> spares = spares(plan, have);
        if (spares.isEmpty()) return plan;
        // a stack of each at most; and what is left of it is used before more is fetched, not made up to a stack again at every tool
        spares.replaceAll((options, n) -> {
            if (n <= MOST_MATERIAL) return n;
            int there = 0;
            for (String o : options) there += have.getOrDefault(o, 0);
            return there >= MOST_MATERIAL / 4 ? Math.min(there, MOST_MATERIAL) : MOST_MATERIAL;
        });
        Plan p;
        try {
            p = draft(goal, have, stored, near, chosen, spares);
        } catch (IllegalStateException x) { return plan; }
        return p.cannot().keySet().equals(plan.cannot().keySet()) ? p : plan;
    }

    /**
     * What the tools are made of that the plan's digs wear out beyond those carried and those it makes: options -> how many. A dig's spares are the
     * best tool of wood or stone it is dug with, else the cheapest that will do; what the dig itself brings is left out (cobblestone for the pickaxe, all but the
     * cobblestone for the axe).
     */
    Map<List<String>, Integer> spares(Plan plan, Map<String, Integer> have) {
        Map<String, Double> uses = usesThere(have);
        Map<List<String>, Integer> out = new LinkedHashMap<>();
        Map<List<String>, Integer> table = null;
        int atTable = 0;
        for (Step s : plan.steps()) {
            if (s instanceof Step.Take t && digSpeeds.uses().containsKey(t.item())) uses.merge(t.item(), (double) t.count() * digSpeeds.uses().get(t.item()), Double::sum);
            if (s instanceof Step.Craft c && digSpeeds.uses().containsKey(c.recipe().output())) uses.merge(c.recipe().output(), (double) c.times() * digSpeeds.uses().get(c.recipe().output()), Double::sum);
            if (!(s instanceof Step.Gather g)) continue;
            Source src = g.source();
            double left = blocks(g) * WEAR;
            String tool, last = null;
            boolean any = false;
            while (left > 0 && (tool = digSpeeds.fastest(src, uses.keySet())) != null) {
                // (a slower one left over, the wooden pickaxe of the first cobblestone, is not what the dig goes on with)
                if (last != null && digSpeeds.ticks(src, tool) > digSpeeds.ticks(src, last)) break;
                double m = Math.min(left, uses.get(tool));
                left -= m;
                any = true;
                if (last == null && rawRecipe(tool) != null) last = tool;
                if (uses.merge(tool, -m, Double::sum) <= 0) uses.remove(tool);
            }
            if (left <= 0 || !any) continue;
            if (last == null) last = digSpeeds.fastest(src, digSpeeds.uses().keySet().stream().filter(t -> rawRecipe(t) != null).toList());   // (an iron one: the next is of stone)
            Recipe r = last == null ? null : rawRecipe(last);
            // stone will not do (diamonds, redstone): the cheapest that does, its ingots and all
            if (r == null) for (String t : src.tools()) {
                if (!digSpeeds.uses().containsKey(t) || madeFrom(t, src.item())) continue;
                for (Recipe q : byOutput.getOrDefault(t, List.of())) if (recipeCost(q) < (r == null ? INF : recipeCost(r))) { r = q; last = t; }
            }
            if (r == null) continue;
            // (by hand it takes longer, but for a few blocks no tool is made)
            if (src.tools().isEmpty() && left * (digSpeeds.ticks(src, DigSpeeds.HAND) - digSpeeds.ticks(src, last)) < WORTH) continue;
            int n = (int) Math.ceil(left / digSpeeds.uses().get(last));
            if (Sources.DEEP.contains(src.item())) n = Math.max(n, 2);   // (with none left it makes two, see hold)
            uses.merge(last, n * digSpeeds.uses().get(last) - left, Double::sum);
            for (var e : slots(r).entrySet()) if (!digs(g, e.getKey())) out.merge(e.getKey(), n * e.getValue(), Integer::sum);
            Recipe tr = r.station() == Recipe.Station.TABLE ? rawRecipe(TABLE) : null;
            if (tr == null || slots(tr).keySet().stream().allMatch(o -> digs(g, o))) continue;
            table = slots(tr);
            atTable += n;
        }
        if (table != null) for (var e : table.entrySet()) out.merge(e.getKey(), (atTable + PER_TABLE - 1) / PER_TABLE * e.getValue(), Integer::sum);
        return out;
    }

    /** The cheapest of {@code options} is dug, with a tool: cobblestone. */
    private boolean dug(List<String> options) {
        String best = null;
        for (String o : options) if (best == null || cost(o) < cost(best)) best = o;
        Chain c = cost(best) == INF ? null : chain(best);
        return c != null && c.raw().equals(best) && !sources.get(best).tools().isEmpty();
    }

    /** One of {@code options} is made of what the gather brings. */
    private boolean digs(Step.Gather g, List<String> options) {
        for (String o : options) {
            Chain c = cost(o) == INF ? null : chain(o);
            if (c != null && (c.raw().equals(g.item()) || g.anyOf().contains(c.raw()))) return true;
        }
        return false;
    }

    /** Whether {@code tool} digs something in the plan faster than every tool carried or {@code already} chosen. */
    private boolean isNew(String tool, Plan plan, Map<String, Integer> have, List<Tool> already) {
        Set<String> there = new HashSet<>();
        for (String t : digSpeeds.uses().keySet()) if (have.getOrDefault(t, 0) > 0) there.add(t);
        for (Tool t : already) there.add(t.item());
        for (Step s : plan.steps()) {
            if (!(s instanceof Step.Gather g)) continue;
            String best = digSpeeds.fastest(g.source(), there);
            if (digSpeeds.ticks(g.source(), tool) < digSpeeds.ticks(g.source(), best == null ? DigSpeeds.HAND : best)) return true;
        }
        return false;
    }

    private static List<Tool> more(List<Tool> tools, Try t) {
        List<Tool> out = new ArrayList<>(tools);
        for (int i = 0; i < out.size(); i++) if (out.get(i).item().equals(t.tool())) { out.set(i, new Tool(t.tool(), out.get(i).count() + t.count())); return out; }
        out.add(new Tool(t.tool(), t.count()));
        return out;
    }

    /** The tools carried and those the plan still gets. */
    private int toolsCarried(Plan plan, Map<String, Integer> have) {
        int n = 0;
        for (String t : digSpeeds.uses().keySet()) n += have.getOrDefault(t, 0);
        for (Step s : plan.steps()) {
            if (s instanceof Step.Take t && digSpeeds.uses().containsKey(t.item())) n += t.count();
            if (s instanceof Step.Craft c && digSpeeds.uses().containsKey(c.recipe().output())) n += c.times();
        }
        return n;
    }

    /**
     * The tools stored, or made of wood or stone, that might pay on this plan, the most promising first: one of each, and
     * as many as the digs wear out (the last at least half: table and wood may pay for several only).
     */
    private List<Try> worthTrying(Plan plan, Map<String, Integer> goal, Map<String, Integer> have, Map<String, Integer> stored, List<Tool> already, double before) {
        List<Try> out = new ArrayList<>();
        int room = MOST_TOOLS - toolsCarried(plan, have);
        // the tools the plan makes by itself, by kind: with a better one it does without all but the first (two wooden pickaxes)
        Map<String, Integer> own = new HashMap<>();
        for (Step s : plan.steps()) if (s instanceof Step.Craft c && digSpeeds.uses().containsKey(c.recipe().output())) own.merge(kind(c.recipe().output()), c.times(), Integer::sum);
        for (Tool a : already) own.merge(kind(a.item()), -a.count(), Integer::sum);
        for (String t : new java.util.TreeSet<>(digSpeeds.uses().keySet())) {
            int most = Math.max(room + Math.max(0, own.getOrDefault(kind(t), 0) - 1), isNew(t, plan, have, already) ? 1 : 0);
            for (Tool a : already) if (a.item().equals(t)) most = Math.min(most, 1);   // (more of them only one by one)
            if (!ofRawItems(t)) most = Math.min(most, stored.getOrDefault(t, 0) - plan.take().getOrDefault(t, 0));
            double blocks = 0;
            for (Step s : plan.steps()) if (s instanceof Step.Gather g && digSpeeds.ticks(g.source(), t) < digSpeeds.ticks(g.source(), DigSpeeds.HAND)) blocks += blocks(g);
            most = (int) Math.min(most, Math.max(1, Math.round(blocks / digSpeeds.uses().get(t))));
            if (goal.containsKey(t) || blocks == 0) continue;
            for (int n = 1; n <= most; n += Math.max(1, most - 1)) {
                Try y = new Try(t, n, 0);
                double saves = before - ticks(plan, have, null, y);
                if (saves >= WORTH) out.add(new Try(t, n, saves));
            }
        }
        out.sort((a, b) -> Double.compare(b.most(), a.most()));
        return out;
    }

    /** "pickaxe" of "stone_pickaxe". */
    private static String kind(String tool) { return tool.substring(tool.lastIndexOf('_') + 1); }

    /** How many blocks a gather breaks. */
    private static double blocks(Step.Gather g) { return g.count() * Sources.blocksPerItem(g.source().blocks().get(0), g.item()); }

    /** Whether a tool is crafted of what is gathered near the surface and crafted by hand (wood, sticks, cobblestone): iron or diamonds are not spent on speed. */
    private boolean ofRawItems(String tool) { return rawRecipe(tool) != null; }

    private Recipe rawRecipe(String item) {
        for (Recipe r : byOutput.getOrDefault(item, List.of())) {
            if (r.station() != Recipe.Station.FURNACE && r.slots().stream().allMatch(s -> s.stream().anyMatch(o -> plain(chain(o))))) return r;
        }
        return null;
    }

    private static boolean plain(Chain c) { return c != null && !Sources.DEEP.contains(c.raw()); }

    /**
     * About how long a plan takes, in ticks, smelting left out: every block is broken with the fastest tool there is by
     * then, until it is worn out. {@code unused}: tools that are got but not used (what the plan would take without
     * their help); {@code extra}: tools that are there from the start; null: none.
     */
    private double ticks(Plan plan, Map<String, Integer> have, Try unused, Try extra) {
        Map<String, Double> uses = usesThere(have);
        if (extra != null) uses.merge(extra.tool(), (double) extra.count() * digSpeeds.uses().get(extra.tool()), Double::sum);
        int idle = unused == null ? 0 : unused.count();
        double sum = plan.take().isEmpty() ? 0 : GO;
        String at = null;
        for (Step s : plan.steps()) {
            String made = null;
            int n = 0;
            if (s instanceof Step.Take t) { made = t.item(); n = t.count(); }
            else sum += s instanceof Step.Gather g && !g.source().blocks().get(0).equals(at) ? GO : STEP;
            if (s instanceof Step.Craft c) { made = c.recipe().output(); n = c.times() * c.recipe().count(); }
            if (idle > 0 && unused.tool().equals(made)) { int i = Math.min(idle, n); idle -= i; n -= i; }
            if (n > 0 && digSpeeds.uses().containsKey(made)) uses.merge(made, (double) n * digSpeeds.uses().get(made), Double::sum);
            if (!(s instanceof Step.Gather g)) continue;
            Source src = g.source();
            at = src.blocks().get(0);
            sum += g.count() * reach(src) * REACH;
            double left = blocks(g);
            String tool;
            while (left > 0 && (tool = digSpeeds.fastest(src, uses.keySet())) != null) {
                double m = Math.min(left, uses.get(tool));
                sum += m * digSpeeds.ticks(src, tool);
                left -= m;
                if (uses.merge(tool, -m, Double::sum) <= 0) uses.remove(tool);
            }
            if (left <= 0) continue;
            // none left: by hand, or with the slowest tool that gets the drop, stopping to make one whenever it is worn out
            String slow = DigSpeeds.HAND;
            for (String t : src.tools()) if (digSpeeds.uses().containsKey(t) && (slow.isEmpty() || digSpeeds.ticks(src, t) > digSpeeds.ticks(src, slow))) slow = t;
            sum += left * digSpeeds.ticks(src, slow);
            if (!slow.isEmpty()) sum += Math.ceil(left / digSpeeds.uses().get(slow)) * GO;
        }
        return sum;
    }

    /** How many blocks the carried tools still break, per kind. */
    private Map<String, Double> usesThere(Map<String, Integer> have) {
        Map<String, Double> uses = new HashMap<>();
        for (var e : digSpeeds.uses().entrySet()) {
            int n = have.getOrDefault(e.getKey(), 0);
            if (n > 0) uses.put(e.getKey(), (double) usesLeft.getOrDefault(e.getKey(), n * e.getValue()));
        }
        return uses;
    }

    /**
     * Whether what the goal is still short of waits for its turn instead of being set aside at once (only with
     * {@link #digSpeeds}). Set aside at once, the 3 cobblestone dug for a pickaxe, or the log for sticks, go to the goal's
     * 900 at the next plan and are gathered again, every round. In turn, the tools and the goal's earlier items use them
     * first, and the goal's count is made up once. Not for a tool, nor for what can't be got again.
     */
    private boolean waits(String item) { return faster && !digSpeeds.uses().containsKey(item) && cost(item) < INF; }

    /** Per plan: faster tools are weighed. */
    private boolean faster;

    /** One plan: {@code tools} first (empty: only those a drop needs), then what {@code spares} are made of (options -> how many), then the goal. */
    private Plan draft(Map<String, Integer> goal, Map<String, Integer> have, Map<String, Integer> stored, Set<String> stationsNear, List<Tool> tools, Map<List<String>, Integer> spares) {
        longDig = oneWooden = false;
        Plan plan = plan1(goal, have, stored, stationsNear, tools, spares);
        if (!oneWooden) return plan;
        // the blocks one wooden pickaxe is for come from several needs (40 cobblestone for the goal, 24 to smelt, 8 for the furnace): more than
        // it lasts in all, and the plan is made again with two
        int dug = 0;
        for (Step s : plan.steps()) {
            if (s instanceof Step.Craft c && c.recipe().output().endsWith("_pickaxe") && !c.recipe().output().startsWith("wooden_")) break;   // (the rest is dug with that)
            if (s instanceof Step.Gather g && g.source().tools().stream().anyMatch(t -> t.startsWith("wooden_"))) dug += g.count();
            if (s instanceof Step.Harden h) dug += h.times();
        }
        if (dug <= 45) return plan;
        longDig = true;
        return plan1(goal, have, stored, stationsNear, tools, spares);
    }

    /** Per plan: one wooden tool will not last for all it has to dig; and whether the plan made do with one. */
    private boolean longDig, oneWooden;

    private Plan plan1(Map<String, Integer> goal, Map<String, Integer> have, Map<String, Integer> stored, Set<String> stationsNear, List<Tool> tools, Map<List<String>, Integer> spares) {
        Draft d = new Draft(have, stored);
        if (stationsNear.contains(TABLE)) d.stationReady.add(Recipe.Station.TABLE);
        d.kit = goal.containsKey(OBSIDIAN) && cost(OBSIDIAN) < INF;
        if (stationsNear.contains(FURNACE)) {
            d.stationReady.add(Recipe.Station.FURNACE);
            d.furnaces = Math.max(1, furnacesNear);
        }
        // the goal's own items first: nothing else may use them
        Map<String, Integer> rest = new LinkedHashMap<>(), missing = new LinkedHashMap<>(), last = new LinkedHashMap<>();
        for (var e : goal.entrySet()) {
            if (d.kit && digsItself(e.getKey())) {
                int left = e.getValue() - d.has(e.getKey());
                if (left > 0) missing.put(e.getKey(), left);
                last.put(e.getKey(), e.getValue());
                continue;
            }
            int left = e.getValue() - d.has(e.getKey());
            if (left > 0) missing.put(e.getKey(), left);
            left -= d.stored(e.getKey());
            if (left > 0 && waits(e.getKey())) { rest.put(e.getKey(), left); continue; }
            left = d.setAside(e.getKey(), e.getValue());
            if (left < e.getValue() && d.lend()) d.aside.put(e.getKey(), e.getValue() - left);
            if (left > 0) rest.put(e.getKey(), left);
        }
        Map<String, String> cannot = new LinkedHashMap<>();
        for (var e : rest.entrySet()) {
            if (cost(e.getKey()) == INF && d.fromHand(e.getKey(), e.getValue()) == null) cannot.put(e.getKey(), why(e.getKey(), 0));
        }
        reserve(d, rest, cannot.keySet());
        if (d.kit) {
            Map<String, Integer> order = new LinkedHashMap<>();
            for (var e : rest.entrySet()) if (!e.getKey().equals(OBSIDIAN) && !kept.contains(e.getKey())) order.put(e.getKey(), e.getValue());
            boolean toMake = rest.containsKey(OBSIDIAN);
            if (toMake) order.put(OBSIDIAN, rest.get(OBSIDIAN));
            for (var e : rest.entrySet()) order.putIfAbsent(e.getKey(), e.getValue());
            order.putAll(last);
            rest = order;
            if (toMake) d.attempt(d::ironForObsidian);   // (when it fails, the obsidian's own expansion below says why)
        }
        Set<String> waiting = new java.util.LinkedHashSet<>(rest.keySet());
        d.waiting(waiting);
        if (!tools.isEmpty()) d.toolsFirst(tools, spares);
        // (used up by this plan as far as the rest of it goes: carried along. No way to them: the plan does without)
        if (!spares.isEmpty()) d.attempt(() -> spares.forEach((options, n) -> d.need(options, n, 1, new HashMap<>())));
        // the cheapest first is not needed for correctness; the goal's order is kept (deterministic)
        for (var e : rest.entrySet()) {
            String item = e.getKey();
            if (cannot.containsKey(item)) continue;
            waiting.remove(item);
            d.waiting(waiting);
            if (waits(item)) e.setValue(d.setAside(item, goal.get(item)));
            // when the expansion can't follow, this item is left out and the rest planned
            String m = d.attempt(() -> {
                int left = e.getValue();
                // a tool made on the way is the goal's; the last kind takes what the rest of the plan left over
                if (kept.contains(item) && d.lend()) left -= d.take(item, left);
                if (last.containsKey(item)) {
                    left -= d.take(item, left);
                    d.joinFrom = d.steps.size();
                }
                if (left > 0) {
                    d.obtain(item, left, 0);
                    d.take(item, left);
                }
            });
            if (m == null && d.lend()) d.aside.merge(item, e.getValue(), Integer::sum);
            if (m != null) cannot.put(item, m.startsWith(NO_WAY) ? why(m.substring(NO_WAY.length()), 0) : "the planner found no way (" + m + ")");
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

    /** A tool that digs {@code item} is made from it (cobblestone: the stone pickaxe; diamond: the diamond one). */
    private boolean digsItself(String item) {
        Source s = sources.get(item);
        return s != null && s.tools().stream().anyMatch(t -> madeFrom(t, item));
    }

    /** Why v1 can't get an item: the first raw item down its cheapest-looking recipe that it can't get. */
    String why(String item, int depth) {
        if (gaveUp.containsKey(item)) return gaveUp.get(item);
        if (Sources.MOB.contains(item)) return "needs mobs";
        if (nether.containsKey(item)) return "needs a nether portal (" + why(cost(OBSIDIAN) == INF ? OBSIDIAN : IGNITER, depth + 1) + ")";
        if (Sources.OTHER_DIMENSION.contains(item)) return "needs the nether or the end";
        Source mob = sources.get(item);
        // a mob's item: its tool is what is missing, not the ingredients of its other recipes (string, another wool)
        if (mob != null && mob.entity() != null) return "needs a tool v1 can't make (" + String.join(" or ", mob.tools()) + ")";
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
        if (item.equals(OBSIDIAN) && cost(WATER_BUCKET) == INF) return "needs water_bucket (" + why(WATER_BUCKET, depth + 1) + ")";
        if (s != null) return "needs a tool v1 can't make (" + String.join(" or ", s.tools()) + ")";
        return byOutput.containsKey(item) ? "no recipe v1 can follow" : "not a block v1 gathers (no recipe either)";
    }
}
