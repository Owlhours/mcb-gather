package mcb.gather.recover;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import mcb.gather.Plan;
import mcb.gather.Planner;
import mcb.gather.Recipe;
import mcb.gather.Source;
import mcb.gather.Step;

/**
 * What a gather run does after a step failed, instead of the same step again: the next of a few ways on ({@link Rung}), in the order
 * {@link #ORDER} has for the kind of failure. Each is tried once for an item and place; when the item is got after all, it starts from the top.
 * Nothing is built without what is missing: a run either has everything or stops and names the rest. {@link Move#onlyLeft} then says that all
 * else is there: whether to build without it is the player's to say, and the caller's to ask.
 *
 * <p>Use: {@link #next} at the start of every round, {@link #failed} after a step that failed, {@link #gained} after one that worked. All three
 * plan through {@link Plans}, so that an item can be set aside by planning without its source; the planner itself knows nothing of this.
 * No game classes, no clock of its own.
 */
public final class Recovery {
    public enum Rung {
        /** The same item, from a place more than {@link Limits#near} blocks from {@link Move#from}. */
        ELSEWHERE,
        /** Another source, recipe or route: the plan does without what failed, and still gets everything. */
        OTHER_WAY,
        /** The rest first, this later. */
        SET_ASIDE,
        /** Home, menus closed, things put down; then it is tried again from there. */
        START_FRESH,
        /** Given up; the rest is still got, and this named at the end. */
        LEAVE,
        /** The run ends and says what is missing. */
        STOP
    }

    /** The order for each kind. No way out of the base is no trouble of one item, any other is as far
     * away: set aside is all that is out there, and what can be made of what is carried is made. For {@link Failure.Kind#STORAGE} the place is
     * the container's, and elsewhere another container.
     */
    public static final Map<Failure.Kind, List<Rung>> ORDER;
    static {
        Map<Failure.Kind, List<Rung>> o = new EnumMap<>(Failure.Kind.class);
        List<Rung> item = List.of(Rung.ELSEWHERE, Rung.OTHER_WAY, Rung.SET_ASIDE, Rung.START_FRESH, Rung.LEAVE, Rung.STOP);
        List<Rung> place = List.of(Rung.ELSEWHERE, Rung.START_FRESH, Rung.OTHER_WAY, Rung.SET_ASIDE, Rung.LEAVE, Rung.STOP);
        o.put(Failure.Kind.NOT_THERE, item);
        o.put(Failure.Kind.UNKNOWN, item);
        o.put(Failure.Kind.CANT_REACH, place);
        o.put(Failure.Kind.NO_ROOM, place);
        o.put(Failure.Kind.NO_TOOL, place);
        o.put(Failure.Kind.MENU, place);
        o.put(Failure.Kind.FULL, List.of(Rung.START_FRESH, Rung.SET_ASIDE, Rung.LEAVE, Rung.STOP));
        o.put(Failure.Kind.RECIPE, List.of(Rung.OTHER_WAY, Rung.SET_ASIDE, Rung.LEAVE, Rung.STOP));
        o.put(Failure.Kind.STORAGE, List.of(Rung.ELSEWHERE, Rung.OTHER_WAY, Rung.START_FRESH, Rung.SET_ASIDE, Rung.LEAVE, Rung.STOP));
        o.put(Failure.Kind.CANT_LEAVE, List.of(Rung.ELSEWHERE, Rung.START_FRESH, Rung.SET_ASIDE, Rung.STOP));
        o.put(Failure.Kind.WALK_HOME, List.of(Rung.ELSEWHERE, Rung.OTHER_WAY, Rung.STOP));
        o.put(Failure.Kind.DIED, List.of(Rung.START_FRESH, Rung.STOP));
        o.put(Failure.Kind.DANGER, List.of(Rung.STOP));
        o.put(Failure.Kind.PLAYER, List.of(Rung.STOP));
        ORDER = java.util.Collections.unmodifiableMap(o);
    }

    /**
     * @param near     two places this many blocks apart or less are the same place
     * @param places   at most this many places for an item, then the next rung
     * @param rungMs   how long a way on that is about what failed may take without getting any of it ({@link Move#until})
     * @param itemMs   how long an item may take in all since it first failed; then it is set aside, left, or the run stops
     * @param deaths   after so many deaths the run still goes on by itself; at the next it ends
     */
    public record Limits(int near, int places, long rungMs, long itemMs, int deaths) {
        public static final Limits DEFAULT = new Limits(32, 3, 10 * 60_000L, 25 * 60_000L, 3);
    }

    public record Place(int x, int y, int z) {
        boolean near(Place o, int d) { if (d == 0) return equals(o); long dx = x - o.x, dz = z - o.z; return dx * dx + dz * dz <= (long) d * d; }
    }

    /** The caller's plan for this round with this planner, storage's {@code notStored} left out of what it offers. */
    public interface Plans { Plan plan(Planner planner, Set<String> notStored); }

    /** A goal item the run ends without: how many are missing, what went wrong, and what the player can do. */
    public record Left(String item, int count, String what, String advice) { }

    /**
     * What to do now.
     *
     * @param rung  null: nothing special, the plan's first step (or, when it has none, everything is there)
     * @param plan  the plan to go on with; after a rung that walks somewhere, ask {@link #next} again: the stations near are others there
     * @param from  for {@link Rung#ELSEWHERE}: the place to get away from
     * @param until when this way on has had its time ({@link Limits#rungMs}); 0: no limit (nothing special, or the rest is done first)
     * @param say   a line for the log and the player
     * @param left  for {@link Rung#STOP}: what is missing
     */
    public record Move(Rung rung, Plan plan, Place from, long until, String say, List<Left> left) {
        public boolean stop() { return rung == Rung.STOP; }

        /** Stopped with everything there but {@link #left}. */
        public boolean onlyLeft() { return stop() && plan.steps().isEmpty() && !left.isEmpty(); }

        /** The same without naming {@code there} as missing (the caller knows where the builder gets it). */
        public Move without(Set<String> there) {
            List<Left> l = left.stream().filter(x -> !there.contains(x.item)).toList();
            return l.size() == left.size() ? this : new Move(rung, plan, from, until, say.substring(0, say.length() - still(left).length()) + still(l), l);
        }
    }

    /** What a plan can do without: raw items' sources, recipes (one, or all of a station), or an item in storage. */
    private record Aside(Set<String> sources, Set<String> recipes, String stored) {
        static Aside of(Step s) {
            return switch (s) {
                case null -> null;
                case Step.Gather g -> new Aside(new TreeSet<>(g.anyOf()), Set.of(), null);
                case Step.Hunt h -> new Aside(Set.of(h.item()), Set.of(), null);
                case Step.Strip sp -> new Aside(Set.of(), Set.of(sp.recipe().id()), null);
                case Step.Craft c -> new Aside(Set.of(), Set.of(c.recipe().id()), null);
                case Step.Smelt m -> new Aside(Set.of(), Set.of(m.recipe().id()), null);
                case Step.Harden h -> new Aside(Set.of(), Set.of(h.recipe().id()), null);
                case Step.Take t -> new Aside(Set.of(), Set.of(), t.item());
                case Step.Fill f -> new Aside(Set.of(), Set.of("fill"), null);
                case Step.Obsidian o -> new Aside(Set.of(mcb.gather.Planner.OBSIDIAN), Set.of(), null);
                case Step.Trip t -> new Aside(new TreeSet<>(t.items().keySet()), Set.of(), null);
            };
        }
    }

    /** What was tried for an item (or, without items, for a place). */
    private static final class Tried {
        final Set<Rung> once = EnumSet.noneOf(Rung.class);
        final List<Place> places = new ArrayList<>();
        /** How little work was left when this was last started from the top. */
        double low = Double.POSITIVE_INFINITY;
        /** When it first failed; -1: not yet, or not since it was taken up again. */
        long since = -1;
    }

    private final List<Recipe> recipes;
    private final Map<String, Source> sources;
    private final Map<String, Integer> fuel;
    private final Limits limits;
    private final Map<Set<String>, Tried> tried = new LinkedHashMap<>();
    /** What the plans do without now, and the failure that led to it; the value's rung: OTHER_WAY, SET_ASIDE (comes back) or LEAVE (does not). */
    private final Map<Aside, Why> aside = new LinkedHashMap<>();
    /** The most ever carried of an item, since the last death. */
    private final Map<String, Integer> most = new java.util.HashMap<>();
    /** Every item a plan can be about. */
    private final Set<String> known;
    private Planner planner, full;
    /** The caller's own planner: asked with while nothing is set aside. */
    private Planner own;
    /** What the caller found out can't be had at all, and why. */
    private final Map<String, String> gone = new LinkedHashMap<>();
    private long until;
    private int deaths;

    private record Why(Failure failure, Rung rung) { }

    public Recovery(List<Recipe> recipes, Map<String, Source> sources, Map<String, Integer> fuel) { this(recipes, sources, fuel, Limits.DEFAULT); }

    public Recovery(List<Recipe> recipes, Map<String, Source> sources, Map<String, Integer> fuel, Limits limits) {
        this.recipes = List.copyOf(recipes);
        this.sources = new LinkedHashMap<>(sources);
        this.fuel = new LinkedHashMap<>(fuel);
        this.limits = limits;
        this.known = new TreeSet<>(sources.keySet());
        for (Recipe r : recipes) known.add(r.output());
    }

    /** The caller's own planner: while nothing is set aside, {@link Plans} is asked with this very one (the caller may know more ways to plan with it). */
    public Recovery own(Planner p) { own = p; built = null; return this; }

    /** The run gave up on {@code item} for good ({@link Planner#without}), {@code p} is its own planner from now on: no way on plans for it any more. */
    public void gone(String item, String why, Planner p) {
        gone.put(item, why);
        full = null;
        own(p);
    }

    /** The raw items, recipes and stored items the plans do without now. */
    public Set<String> without() {
        Set<String> out = new TreeSet<>();
        for (Aside a : aside.keySet()) { out.addAll(a.sources); out.addAll(a.recipes); if (a.stored != null) out.add(a.stored); }
        return out;
    }

    /** The way on taken last has had its time: the caller ends it and reports the failure it was for once more. */
    public boolean overtime(long now) { return until > 0 && now > until; }

    /**
     * The start of a round: the plan without what is set aside. When nothing else is left to do, what was set aside is taken up again, once,
     * from home; what fails then too is left, and the run stops with the list.
     */
    public Move next(Plans plans, long now) {
        Plan p = plan(plans, aside.keySet());
        if (!p.steps().isEmpty() || p.cannot().isEmpty()) return new Move(null, p, null, 0, null, List.of());
        Plan back = takeUp(plans, null, true);
        if (back != null) return move(Rung.START_FRESH, back, null, -1, "Everything else is there. It goes home and tries again what it had set aside.");
        return stop(plans, p, null);
    }

    /**
     * {@code items} were got ({@code have}: all that is carried now): what was tried for them starts from the top, if there is less work left than
     * when it last did, or more of one of them is carried than ever before. A table made again because the last one can't be reached, or dirt
     * fetched again that the way home uses up, is neither; without this the run would go on for ever. Also for a step still going on, as soon as it brings something: its time ({@link #overtime}) is over then.
     */
    public void gained(Set<String> items, Map<String, Integer> have, Plans plans) {
        until = 0;
        boolean more = false;
        for (String i : items) more |= have.getOrDefault(i, 0) > most.getOrDefault(i, 0);
        have.forEach((i, n) -> most.merge(i, n, Math::max));
        double left = -1;
        for (var e : tried.entrySet()) {
            if (e.getKey().stream().noneMatch(items::contains)) continue;
            if (left < 0) {
                if (full == null) full = without(Set.of(), true);
                left = Progress.left(plans.plan(full, known));   // (as if storage were empty: it may name what it does not give)
            }
            if (!more && left >= e.getValue().low - 1e-6) continue;
            Tried t = new Tried();
            t.low = Math.min(left, e.getValue().low);
            e.setValue(t);
        }
    }

    /** {@link #gained} for a step that worked. */
    public void worked(Step step, Map<String, Integer> have, Plans plans) {
        Set<String> got = new TreeSet<>(Failure.items(step));
        Recipe r = step instanceof Step.Craft c ? c.recipe() : step instanceof Step.Smelt s ? s.recipe() : null;
        if (r != null && r.station() == Recipe.Station.TABLE) got.add(Planner.TABLE);   // (a table was reached, opened)
        if (r != null && r.station() == Recipe.Station.FURNACE) got.add(Planner.FURNACE);
        // (what is about the place is over once something is dug up elsewhere; a craft can be made shut in)
        if (step instanceof Step.Gather) for (Failure.Kind k : Failure.Kind.values()) got.add(k.name());
        gained(got, have, plans);
    }

    /** What the tries are counted for: the items, or the kind when it is about the place. */
    private static Set<String> key(Failure f) { return f.items().isEmpty() ? Set.of(f.kind().name()) : f.items(); }

    /** {@code step} failed at {@code at} (null step: a walk, or the chest at the site): the next way on. */
    public Move failed(Step step, Failure f, Place at, Plans plans, long now) {
        if (f.kind() == Failure.Kind.DIED) {   // (over the whole run, whatever was got in between)
            Plan p = plan(plans, aside.keySet());
            most.clear();   // (all of it is to be got again)
            for (Tried t : tried.values()) t.low = Double.POSITIVE_INFINITY;
            return ++deaths > limits.deaths ? stop(plans, p, f) : move(Rung.START_FRESH, p, at, -1, "You died. It goes on from the start.");
        }
        Tried t = tried.computeIfAbsent(key(f), k -> new Tried());
        if (t.since < 0) t.since = now;
        boolean late = now - t.since > limits.itemMs;
        Aside a = aside(step, f);
        int near = f.kind() == Failure.Kind.STORAGE ? 0 : limits.near;
        Plan as = plan(plans, aside.keySet());
        for (Rung r : ORDER.get(f.kind())) {
            switch (r) {
                case ELSEWHERE -> {
                    if (late || t.places.size() >= limits.places || t.places.stream().anyMatch(p -> p.near(at, near))) continue;
                    t.places.add(at);
                    return move(r, as, at, now, f.what() + " It tries again from another place.");
                }
                case OTHER_WAY -> {
                    if (t.once.contains(r)) continue;
                    if (a == null) { if (late) continue; t.once.add(r); return move(r, as, at, now, f.what() + " It tries another way."); }   // (another cell to stand on, digging, no chest at the site: the caller's)
                    Plan p = plan(plans, with(a));
                    if (p.steps().isEmpty() || !as.cannot().keySet().containsAll(p.cannot().keySet())) continue;
                    t.once.add(r);
                    aside.put(a, new Why(f, r));
                    return move(r, p, at, -1, f.what() + " It goes on without " + name(a) + ".");
                }
                case SET_ASIDE, LEAVE -> {
                    if (a == null || r == Rung.LEAVE && !t.once.contains(Rung.SET_ASIDE) || !t.once.add(r)) continue;
                    Why before = aside.put(a, new Why(f, r));
                    Plan p = plan(plans, aside.keySet());
                    if (p.steps().isEmpty()) p = takeUp(plans, a, false);
                    if (p == null) {   // nothing else to do
                        if (r == Rung.LEAVE) continue;
                        t.once.remove(r);
                        if (before == null) aside.remove(a); else aside.put(a, before);
                        continue;
                    }
                    t.since = -1;
                    return move(r, p, at, -1, f.what() + (r == Rung.LEAVE ? " It gives up on " + name(a) + " and gets the rest." : " It gets the rest first and comes back to " + name(a) + " later."));
                }
                case START_FRESH -> {
                    if (late || !t.once.add(r)) continue;
                    return move(r, as, at, now, f.what() + " It goes home and tries again from there.");
                }
                case STOP -> {
                    if (a == null || Failure.PLACE.contains(f.kind())) return stop(plans, as, f);
                    aside.put(a, new Why(f, Rung.LEAVE));
                    Plan p = plan(plans, aside.keySet());
                    // (something to do without it after all: it is given up, the run is not)
                    return p.steps().isEmpty() ? stop(plans, p, f) : move(Rung.LEAVE, p, at, -1, f.what() + " It gives up on " + name(a) + " and gets the rest.");
                }
            }
        }
        throw new AssertionError("no STOP for " + f.kind());
    }

    /** What to do without after this failure; null when that is nothing a plan knows. Without a table to go to, nothing is made at one. */
    private Aside aside(Step step, Failure f) {
        if (f.kind() == Failure.Kind.CANT_LEAVE) return new Aside(new TreeSet<>(sources.keySet()), Set.of(), null);
        Recipe r = step instanceof Step.Craft c ? c.recipe() : step instanceof Step.Smelt s ? s.recipe() : null;
        if (r == null || f.kind() != Failure.Kind.CANT_REACH && f.kind() != Failure.Kind.NO_ROOM) return Aside.of(step);
        Set<String> all = new TreeSet<>();
        for (Recipe o : recipes) if (o.station() == r.station()) all.add(o.id());
        return new Aside(Set.of(), all, null);
    }

    /** {@code now}: -1 for a way on without a time limit. */
    private Move move(Rung r, Plan p, Place from, long now, String say) {
        until = now < 0 ? 0 : now + limits.rungMs;
        return new Move(r, p, from, until, say, List.of());
    }

    /** What was set aside is taken up again ({@code but}: except this), if that gives something to do: the plan, else null. */
    private Plan takeUp(Plans plans, Aside but, boolean fromHome) {
        Set<Aside> stay = new LinkedHashSet<>(), back = new LinkedHashSet<>();
        for (var e : aside.entrySet()) (e.getValue().rung != Rung.LEAVE && !e.getKey().equals(but) ? back : stay).add(e.getKey());
        if (back.isEmpty()) return null;
        Plan p = plan(plans, stay);
        if (p.steps().isEmpty()) return null;
        for (Aside a : back) {
            Tried t = tried.computeIfAbsent(key(aside.remove(a).failure), k -> new Tried());
            t.once.add(Rung.SET_ASIDE);   // (not a second time: it is left then)
            if (fromHome) t.once.add(Rung.START_FRESH);
            t.since = -1;
        }
        return p;
    }

    private Set<Aside> with(Aside a) {
        Set<Aside> s = new LinkedHashSet<>(aside.keySet());
        s.add(a);
        return s;
    }

    private String name(Aside a) {
        if (a.recipes.size() == 1) { String id = a.recipes.iterator().next(); return "the recipe " + id.substring(id.indexOf(':') + 1).replace('_', ' '); }
        if (!a.recipes.isEmpty()) return "what is made " + (recipes.stream().anyMatch(r -> r.station() == Recipe.Station.FURNACE && a.recipes.contains(r.id())) ? "in a furnace" : "at a crafting table");
        if (a.stored != null) return a.stored.replace('_', ' ') + " from storage";
        return a.sources.size() == sources.size() ? "all that is out there" : Failure.name(a.sources);
    }

    /** {@code f}: the failure that ends the run; null when there is just nothing more to do. */
    private Move stop(Plans plans, Plan p, Failure f) {
        List<Left> left = new ArrayList<>();
        Set<String> never = plan(plans, Set.of()).cannot().keySet();   // (nothing to do with what was set aside)
        for (var e : p.missing().entrySet()) {
            String item = e.getKey();
            Failure why = null;
            if (p.cannot().containsKey(item) && !never.contains(item)) {
                // (two of them together, all kinds of logs one after the other: the last one)
                for (var a : aside.entrySet()) { why = a.getValue().failure; if (plan(plans, Set.of(a.getKey())).cannot().containsKey(item)) break; }
            }
            if (why == null && !p.cannot().containsKey(item)) why = f;
            left.add(why != null ? new Left(item, e.getValue(), why.what(), why.advice())
                : new Left(item, e.getValue(), "It can't get this: " + p.cannot().getOrDefault(item, "not yet there") + ".", "Bring it yourself, or put it in a supply chest."));
        }
        until = 0;
        String say = f != null ? f.what() : left.isEmpty() ? "Everything is there." : "Everything it can get is there.";
        return new Move(Rung.STOP, p, null, 0, say + still(left), left);
    }

    private static String still(List<Left> left) {
        if (left.isEmpty()) return "";
        StringBuilder say = new StringBuilder(" Still missing:");
        for (Left l : left) say.append(' ').append(l.count).append(' ').append(l.item.replace('_', ' ')).append(',');
        say.setCharAt(say.length() - 1, '.');
        return say.toString();
    }

    private Set<Aside> built;

    private Plan plan(Plans plans, Set<Aside> without) {
        if (planner == null || !without.equals(built)) {
            planner = without.isEmpty() && own != null ? own : without(without, true);
            built = new LinkedHashSet<>(without);
        }
        Set<String> notStored = new TreeSet<>();
        for (Aside a : without) if (a.stored != null) notStored.add(a.stored);
        Plan p = plans.plan(planner, notStored);
        if (without.isEmpty() || p.cannot().isEmpty()) return p;
        // without stone there is no furnace, and the planner still counts on what it would smelt (charcoal for torches, with coal about)
        Plan cold = plans.plan(without(without, false), notStored);
        return cold.cannot().size() < p.cannot().size() ? cold : p;
    }

    private Planner without(Set<Aside> without, boolean smelting) {
        Map<String, Source> s = new LinkedHashMap<>(sources);
        Set<String> no = new TreeSet<>();
        for (Aside a : without) { s.keySet().removeAll(a.sources); no.addAll(a.recipes); }
        Planner p = new Planner(recipes.stream().filter(r -> !no.contains(r.id()) && (smelting || r.station() != Recipe.Station.FURNACE)).toList(), s, fuel);
        for (var e : gone.entrySet()) p = p.without(e.getKey(), e.getValue());
        return p;
    }
}
