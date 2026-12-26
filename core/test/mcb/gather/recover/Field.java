package mcb.gather.recover;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import mcb.gather.Books;
import mcb.gather.Plan;
import mcb.gather.Planner;
import mcb.gather.Recipe;
import mcb.gather.Step;

/**
 * A run on a virtual inventory whose steps can fail, by {@link #trouble}. Played with {@link Recovery} ({@link #run}) or with today's rule in
 * GatherRun: plan again, and the same failure three times in a row, or one failed walk home, ends the run ({@link #threeStrikes}). A step may
 * only use what is carried; anything else is an {@link AssertionError}.
 */
final class Field {
    /** Why this step fails now, or null when it works. */
    interface Trouble { String why(Step s, Field f); }

    final Books book;
    final Map<String, Integer> goal, inv = new TreeMap<>(), store = new TreeMap<>();
    final Set<String> near = new HashSet<>();
    /** The step null is the walk home. */
    Trouble trouble = (s, f) -> null;
    /** Where the bot is; {@link Recovery.Rung#ELSEWHERE} moves it 100 blocks on. */
    int x;
    /** The clock, in ms: a step takes 30 s. */
    long now;
    boolean atHome;
    /** Dirt a failed walk home uses up. */
    int climbs;
    final List<Recovery.Move> moves = new ArrayList<>();
    final List<String> log = new ArrayList<>();
    /** What {@link #run} ended with; null: everything there and home. */
    Recovery.Move end;

    Field(Books book, Map<String, Integer> goal) { this.book = book; this.goal = goal; }

    int has(String i) { return inv.getOrDefault(i, 0); }

    boolean hasAll() { return goal.entrySet().stream().allMatch(e -> has(e.getKey()) >= e.getValue()); }

    Recovery.Place place() { return new Recovery.Place(x, 64, 0); }

    Plan plan(Planner p, Set<String> notStored) {
        Map<String, Integer> st = new LinkedHashMap<>(store);
        st.keySet().removeAll(notStored);
        return p.plan(goal, inv, st, near, null);
    }

    /** Plays the run with the ladder; the number of rounds. */
    int run(Recovery r, int max) {
        for (int round = 1; round <= max; round++) {
            Recovery.Move m = r.next(this::plan, now);
            // (home first: the plan of this move counted on the stations here)
            if (m.rung() != null) { take(m); if (m.stop()) { end = m; return round; } continue; }
            Step s = m.plan().steps().isEmpty() ? null : m.plan().first();
            String why = play(s);
            if (why == null) {
                if (s == null) return round;
                r.worked(s, inv, this::plan);
                continue;
            }
            // (GatherRun forgets a station it could not walk to, and climbs home on the build's own blocks)
            if (why.startsWith("could not walk to the ")) { String st = why.contains("furnace") ? Planner.FURNACE : Planner.TABLE; near.remove(st); inv.put(st, 0); }
            if (s == null && climbs > 0) inv.merge("dirt", -Math.min(climbs, has("dirt")), Integer::sum);
            Recovery.Move way = r.failed(s, Failure.of(why, s), place(), this::plan, now);
            take(way);
            if (way.stop()) { end = way; return round; }
        }
        throw new AssertionError("no end after " + max + " rounds: " + log.subList(Math.max(0, log.size() - 8), log.size()));
    }

    private void take(Recovery.Move m) {
        moves.add(m);
        log.add(m.rung() + ": " + m.say());
        if (m.rung() == Recovery.Rung.ELSEWHERE) { x += 100; near.clear(); atHome = false; }
        if (m.rung() == Recovery.Rung.START_FRESH) { x = 0; near.clear(); }
    }

    /** Today's rule: null when it got everything and home, else the text the run ended with. */
    String threeStrikes(int max) {
        String last = null;
        int same = 0;
        for (int round = 1; round <= max; round++) {
            Plan p = plan(book.planner(), Set.of());
            Step s = p.steps().isEmpty() ? null : p.first();
            String why = play(s);
            if (why == null) { if (s == null) return null; same = 0; continue; }
            if (s == null) return why;
            if (why.equals(last)) same++; else { same = 1; last = why; }
            if (same >= 3) return why;
        }
        throw new AssertionError("no end after " + max + " rounds");
    }

    /** The step played last. */
    Step last;

    /** One step, which has to work. */
    void run1(Step s) { String why = play(s); if (why != null) throw new AssertionError(why); }

    private String play(Step s) {
        last = s;
        now += 30_000;
        String why = trouble.why(s, this);
        log.add((s == null ? "walk home" : s.toString()) + (why == null ? "" : ": " + why));
        if (why != null) return why;
        switch (s) {
            case null -> { if (!hasAll()) throw new AssertionError("home without " + goal + ", carried " + inv); atHome = true; }
            case Step.Take t -> { use(store, t.item(), t.count(), s); inv.merge(t.item(), t.count(), Integer::sum); }
            case Step.Gather g -> {
                if (!g.source().tools().isEmpty() && g.source().tools().stream().noneMatch(t -> has(t) > 0)) throw new AssertionError("no tool for " + s + ", carried " + inv);
                inv.merge(g.item(), g.count(), Integer::sum);
            }
            case Step.Craft c -> {
                station(c.recipe().station(), s);
                int n = c.times();
                // (the first craft may count planks a later step only makes: as many as there is enough for, as the client does)
                while (n > 0 && !enough(c, n)) n--;
                if (n == 0) throw new AssertionError("short for " + s + " " + c.uses() + ", carried " + inv);
                int k = n;
                c.uses().forEach((i, all) -> use(inv, i, Math.min(has(i), share(all, k, c.times())), s));
                inv.merge(c.recipe().output(), n * c.recipe().count(), Integer::sum);
            }
            case Step.Smelt m -> {
                station(Recipe.Station.FURNACE, s);
                m.uses().forEach((i, n) -> use(inv, i, n, s));
                use(inv, m.fuel(), m.fuelCount(), s);
                inv.merge(m.recipe().output(), m.times(), Integer::sum);
            }
            case Step.Fill f -> throw new AssertionError("no plan here has " + s);
            case Step.Hunt h -> {
                if (has(h.tool()) == 0) throw new AssertionError("no " + h.tool() + " for " + s + ", carried " + inv);
                inv.merge(h.item(), h.count(), Integer::sum);
            }
            case Step.Obsidian o -> throw new AssertionError("no plan here has " + s);
            case Step.Strip sp -> throw new AssertionError("no plan here has " + s);
            case Step.Trip t -> throw new AssertionError("no plan here has " + s);
            case Step.Harden h -> throw new AssertionError("no plan here has " + s);
        }
        return null;
    }

    private static int share(int all, int k, int times) { return (all * k + times - 1) / times; }

    private boolean enough(Step.Craft c, int n) {
        int need = n * c.recipe().slots().size(), have = 0;
        for (var e : c.uses().entrySet()) have += Math.min(has(e.getKey()), share(e.getValue(), n, c.times()));
        return have >= need;
    }

    private void station(Recipe.Station st, Step s) {
        if (st == Recipe.Station.HAND) return;
        String i = st == Recipe.Station.TABLE ? Planner.TABLE : Planner.FURNACE;
        if (near.contains(i)) return;
        use(inv, i, 1, s);
        near.add(i);
    }

    private static void use(Map<String, Integer> from, String i, int n, Step s) {
        int have = from.getOrDefault(i, 0);
        if (have < n) throw new AssertionError("short of " + n + " " + i + " for " + s + " in " + from);
        from.put(i, have - n);
    }

    static Recovery recovery(Books b) { return new Recovery(b.recipes(), b.sources(), b.fuel()); }

    /** One failure in {@code oneIn} steps, of a random kind the step can have; a text no table knows among them. */
    static Trouble random(Random r, int oneIn, Set<String> never) {
        List<String> craft = List.of("the crafting_table did not open", "could not fill the grid", "could not walk to the crafting_table at 1, 2, 3 (a new one next time)", "no room to put down a crafting_table",
            "no crafting_table carried", "the game gives nothing for this craft", "no room in the inventory for what was crafted", "a text nobody has seen");
        List<String> smelt = List.of("the furnace did not open", "the furnace ran out of fuel", "could not walk to the furnace", "ran out of an item while loading the furnace", "the furnace closed");
        List<String> dig = List.of("Baritone found no %s to mine", "no %s gathered in 3 minutes", "could not walk out of the base", "Baritone keeps going for the base's own blocks", "a text nobody has seen");
        return (s, f) -> {
            if (s instanceof Step.Gather g && never.contains(g.item())) return "Baritone found no " + g.label() + " to mine";
            if (r.nextInt(oneIn) > 0) return null;
            return switch (s) {
                case null -> "could not walk back to where it started (30 blocks away, y 60 vs 70)";
                case Step.Take t -> "could not take anything out of storage";
                case Step.Gather g -> dig.get(r.nextInt(dig.size())).formatted(g.label());
                case Step.Craft c -> craft.get(r.nextInt(craft.size()));
                case Step.Smelt m -> smelt.get(r.nextInt(smelt.size()));
                case Step.Hunt h -> "a text nobody has seen";
                default -> null;   // (no plan here has the rest)
            };
        };
    }
}
