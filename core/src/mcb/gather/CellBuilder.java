package mcb.gather;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import mcb.gather.PortalPlan.Cell;
import mcb.gather.PortalPlan.Stage;
import mcb.gather.PortalPlan.Want;

/**
 * Turns a few dozen cells into what they should be, one operation at a time: asked with the world as it is now, it says
 * what to do next (break this, put a block there, walk there), so a cell that changes behind its back is simply seen
 * again. Lava in the zone comes before everything else, whenever it shows up. No game: the client does the operations.
 *
 * <p>From where the player stands first, then from the nearest place it can walk to. A block goes against a face the eye
 * can see; what hides one is dug away if nothing needs it and no lava is behind it; only when there is no other way is a
 * face used that is hidden ({@link Op#blind}; the vanilla server allows it, some servers would not).
 */
public final class CellBuilder {
    /** What a cell is now. WEAK: a full block a fireball breaks. FLOW: lava that is not a source. OTHER: anything not a full
     *  block (a chest, a slab). FIXED: can't be broken. UNKNOWN: not loaded. */
    public enum Kind {
        AIR, PLANT, WEAK, STRONG, OBSIDIAN, FIXED, LAVA, FLOW, WATER, FIRE, PORTAL, OTHER, UNKNOWN;

        boolean full() { return this == WEAK || this == STRONG || this == OBSIDIAN || this == FIXED; }
        boolean lava() { return this == LAVA || this == FLOW; }
        /** A block can be put into it as it is. */
        boolean open() { return this == AIR || this == PLANT || lava() || this == WATER || this == FIRE; }
        boolean walk() { return this == AIR || this == PLANT; }
    }

    public interface World { Kind at(int x, int y, int z); }

    public enum Do { BREAK, PLACE, WALK, WAIT, DONE, STUCK }

    /** WAIT: half a second, for lava to run off. WALK with {@code why} {@link #AWAY}: at once and straight, the feet are in or beside lava or fire. WALK with {@code blind}: no plain way there, the walker may dig and bridge. PLACE: into {@code cell}, against the neighbour {@code against}, a block that is {@code want}. */
    public record Op(Do what, Cell cell, Cell against, Want want, boolean blind, String why) {
        @Override public String toString() { return what + " " + cell + (what == Do.PLACE ? " " + want + " on " + against : "") + (blind ? " (hidden)" : "") + " [" + why + "]"; }
    }

    public static final String AWAY = "away from lava or fire";
    static final double REACH = 4.3, EYE = 1.62;
    static final int[][] N6 = {{0, -1, 0}, {1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}, {0, 1, 0}};

    private final List<Stage> stages;
    /** Added when lava stays out of reach, or null. */
    private Stage stairs;
    private final Map<Cell, Want> last;
    /** Lava goes from all of it if it can be reached, and has to go from {@code lavaNear}. */
    private final Set<Cell> lavaZone, lavaNear;
    /** The feet's height on the walkway: no standing lower (a hole it dug itself is hard to get out of), nor much higher but
     *  for the stairs. */
    private final int level;
    /** The cells the plan keeps clear to stand in. */
    private final Set<Cell> network = new java.util.LinkedHashSet<>();
    /** Every cell some stage wants clear. */
    private final Set<Cell> clear = new HashSet<>();
    /** Wanted by the first stage only, to build from. */
    private final Set<Cell> scaffold = new HashSet<>();
    private int stage;
    /** Lava sources seen last time, and how many more times to wait for what ran from a filled one to run off. */
    private int sources, wait, pushed;
    /** The wants of the stages so far: what holds now must not be dug away for a view. */
    private Map<Cell, Want> now = Map.of();
    /** Operations that did not take, by what they were: not tried again after three. */
    private final Map<String, Integer> failed = new LinkedHashMap<>();

    public CellBuilder(List<Stage> stages, Set<Cell> lavaZone, Set<Cell> lavaNear, Stage stairs, int level) {
        this.lavaNear = lavaNear;
        this.level = level;
        this.stages = new ArrayList<>(stages);
        this.stairs = stairs;
        this.last = PortalPlan.last(stages);
        for (var e : stages.get(0).wants().entrySet()) if (e.getKey().y() == level && e.getValue() == Want.AIR) network.add(e.getKey());
        for (Stage st : stages) for (var e : st.wants().entrySet()) if (e.getValue() == Want.AIR) clear.add(e.getKey());
        if (stages.size() > 1) {
            scaffold.addAll(stages.get(0).wants().keySet());
            for (Stage st : stages.subList(1, stages.size())) scaffold.removeAll(st.wants().keySet());
        }
        this.lavaZone = lavaZone;
    }

    static boolean ok(Want w, Kind k) {
        return switch (w) {
            case AIR -> k == Kind.AIR;
            case SOLID -> k.full();
            case BLAST -> k == Kind.STRONG || k == Kind.OBSIDIAN || k == Kind.FIXED;
            case OBSIDIAN -> k == Kind.OBSIDIAN;
        };
    }

    /** Lava that can get at the shell: all of it at floor level and up; deeper down only what is open to the top (lava does
     *  not rise, and digging down to a covered pocket would let it out). */
    boolean loose(World w, Cell c) {
        if (c.y() >= level - 2) return true;
        Kind up = at(w, c.add(0, 1, 0));
        return !up.full() && !up.lava();
    }

    static Kind at(World w, Cell c) { return w.at(c.x(), c.y(), c.z()); }

    /** The client did {@code op} and the cell did not change. */
    public void failed(Op op) { failed.merge(key(op), 1, Integer::sum); }

    private static String key(Op op) { return op.what() + " " + op.cell() + " " + op.against(); }

    private boolean given(Op op) { return failed.getOrDefault(key(op), 0) >= 3; }

    /** Cells not yet what they should be in the end (the walkway to build from is no matter then), lava left in the zone included. */
    public List<Cell> open(World w) {
        List<Cell> l = new ArrayList<>();
        for (var e : last.entrySet()) if (!ok(e.getValue(), at(w, e.getKey())) && !scaffold.contains(e.getKey())) l.add(e.getKey());
        for (Cell c : lavaNear) if (at(w, c).lava() && loose(w, c) && (!last.containsKey(c) || scaffold.contains(c))) l.add(c);
        return l;
    }

    public String stageName() { return stage < stages.size() ? stages.get(stage).name() : "check"; }

    /** Where it was sent since the last block broken or placed: a sixth time to the same place is no use. */
    private final Map<Cell, Integer> visits = new LinkedHashMap<>();

    /** The next operation for a player with its feet at (px, py, pz). */
    public Op next(World w, double px, double py, double pz) {
        for (int i = 0; ; i++) {
            Op op = decide(w, px, py, pz);
            if (op.what() == Do.BREAK || op.what() == Do.PLACE) visits.clear();
            if (op.what() != Do.WALK || op.why().equals(AWAY) || i > 50 || visits.merge(op.cell(), 1, Integer::sum) <= 5) return op;
            for (int j = 0; j < 3; j++) failed(op);
        }
    }

    private Op decide(World w, double px, double py, double pz) {
        List<Place> places = places(w, px, py, pz);
        Place here = places.get(0);
        if (danger(w, here.cell)) {
            Op op = escape(w, here.cell);
            if (op != null) return op;
        }
        if (here.cell.y() < level) {   // fell or walked into a hole: out of it first
            Op out = out(w, here, places, "out of a hole");
            if (out != null) return out;
        }
        now = PortalPlan.last(stages.subList(0, Math.min(stage + 1, stages.size())));
        // lava sources first; then fires; then what still runs where something is to be built or walked (most of it is gone by
        // itself a few seconds after its source: filling that would cost a block for every cell)
        Map<Cell, Want> lava = new LinkedHashMap<>(), fire = new LinkedHashMap<>(), runs = new LinkedHashMap<>();
        for (Cell c : lavaZone) {
            Kind k = at(w, c);
            if (k == Kind.LAVA && loose(w, c)) lava.put(c, fill(c));
            else if (k == Kind.FIRE) fire.put(c, Want.AIR);
            else if (k == Kind.FLOW && loose(w, c) && matters(here.cell, c)) runs.put(c, fill(c));
        }
        for (Cell c : feeding(w, runs.keySet())) lava.put(c, fill(c));
        if (lava.size() < sources) wait = 14;   // (7 s: it runs 7 cells and goes a cell each half second)
        sources = lava.size();
        Op first = work(w, lava, places, Set.of(), "lava");
        if (first == null) first = work(w, fire, places, Set.of(), "fire");
        if (first != null) return first;
        if (!runs.isEmpty()) {
            Op up = climb(w, lava.keySet(), places);
            if (up != null) return up;
            if (wait-- > 0 && lava.isEmpty()) return new Op(Do.WAIT, here.cell, null, null, false, "lava running off");
            // dammed beside the cells that are to be clear, not in them: there it would only be dug out and come again
            runs.keySet().removeIf(clear::contains);
            Op op = work(w, runs, places, Set.of(), "running lava");
            if (op != null) { if (op.what() == Do.PLACE) wait = 3; return op; }
        }
        // each stage together with the ones before it (what a later stage changes holds): damage to the walkway is mended
        Map<Cell, Want> held = null;   // from the first stage not yet done on: what an earlier one wants, a later one may not undo
        for (int i = stage; i < stages.size(); i++) {
            now = PortalPlan.last(stages.subList(0, i + 1));
            Map<Cell, Want> left = left(w, now);
            if (left.isEmpty()) { if (i == stage) stage++; else for (var e : now.entrySet()) held.putIfAbsent(e.getKey(), e.getValue()); continue; }
            if (held == null) held = new LinkedHashMap<>(now);
            else {
                for (var e : now.entrySet()) held.putIfAbsent(e.getKey(), e.getValue());
                final Map<Cell, Want> h = held; left.entrySet().removeIf(e -> h.containsKey(e.getKey()) && h.get(e.getKey()) != e.getValue()); }
            Set<Cell> only = stages.get(i).from();
            Op op = null;
            if (!only.isEmpty()) {   // (the plug: from outside; the rest of what is left from anywhere)
                Map<Cell, Want> in = left(w, stages.get(i).wants());
                in.keySet().retainAll(left.keySet());
                op = work(w, in, places, only, stages.get(i).name());
                left.keySet().removeAll(stages.get(i).wants().keySet());
            }
            if (op == null) op = work(w, left, places, Set.of(), stages.get(i).name());
            if (op != null) return op;
            // nothing in this stage can be done now: a later one may open the way
        }
        Map<Cell, Want> left = left(w, last);
        for (Cell c : lavaNear) if (at(w, c) == Kind.FLOW && loose(w, c) && !clear.contains(c)) lava.put(c, fill(c));   // (what is left of it near the frame)
        if (!lava.isEmpty() && sources == 0 && wait-- > 0) return new Op(Do.WAIT, here.cell, null, null, false, "lava running off");
        Op op2 = work(w, lava, places, Set.of(), "running lava");
        if (op2 != null) return op2;
        boolean inside = last.get(here.cell) == Want.AIR && !scaffold.contains(here.cell) && stages.size() > 1;   // (in the tunnel: not shut in there)
        if (left.isEmpty() && open(w).isEmpty() || !inside && open(w).isEmpty()) return new Op(Do.DONE, null, null, null, false, "all cells as wanted" + (lava.isEmpty() ? "" : "; lava further out left alone: " + lava.keySet()));
        // cut off by lava whose source is out of reach: pushed back a cell at a time, whatever the cell is to be in the end
        if (pushed < 200) {
            Map<Cell, Want> any = new LinkedHashMap<>();
            for (Cell c : lavaZone) if (at(w, c) == Kind.FLOW && loose(w, c)) any.put(c, Want.SOLID);
            Op op = work(w, any, places, Set.of(), "pushing lava back");
            if (op != null) { pushed++; if (op.what() == Do.PLACE) wait = 3; return op; }
        }
        if (!network.contains(here.cell)) {   // cut off from the walkway: back to it
            Op out = out(w, here, places, "back to the walkway");
            if (out != null) return out;
        }
        Op up = climb(w, lava.keySet(), places);
        if (up != null) return up;
        if (stairs != null && !lava.isEmpty()) {
            stages.add(stairs);
            last.putAll(stairs.wants());
            stairs = null;
            return decide(w, px, py, pz);
        }
        List<Cell> o = open(w);
        StringBuilder sb = new StringBuilder(o.size() + " cells left:");
        for (Cell c : o.subList(0, Math.min(6, o.size()))) sb.append(' ').append(c).append('=').append(at(w, c)).append(last.containsKey(c) ? "(want " + last.get(c) + ")" : "").append(',');
        return new Op(Do.STUCK, null, null, null, false, sb.toString());
    }

    private Want fill(Cell c) { return last.get(c) == Want.BLAST ? Want.BLAST : Want.SOLID; }

    /** Running lava that is in the way: in a cell of the plan, or beside the walkway or the player. */
    private boolean matters(Cell here, Cell c) {
        if (last.containsKey(c)) return true;
        for (int[] d : N6) { Cell n = c.add(d[0], d[1], d[2]); if (clear.contains(n) || n.equals(here) || d[1] == 0 && network.contains(n.add(0, 1, 0))) return true; }
        return false;
    }

    /** Up a pillar next to a source out of reach from the ground (the walker puts the blocks under itself), or null. */
    private Op climb(World w, Set<Cell> lava, List<Place> places) {
        for (int h = 1; h <= 9; h++) for (Place p : places) {
            Cell t = p.cell.add(0, h, 0);
            boolean near = false;
            for (Cell c : lava) near |= at(w, c) == Kind.LAVA && d2(t.add(0, 1, 0), c) <= 25;
            if (!near) continue;
            Op op = new Op(Do.WALK, t, null, null, true, "up to a lava source");
            if (given(op)) continue;
            boolean free = true;
            for (int y = 1; free && y <= h + 1; y++) {
                Cell n = p.cell.add(0, y, 0);
                free = at(w, n).walk() && !besideLava(w, n);
            }
            if (!free) continue;
            Place top = new Place(t, t.x() + 0.5, t.y(), t.z() + 0.5, false);
            for (Cell c : lava) if (at(w, c) == Kind.LAVA) for (int how : new int[] {SEEN, BLIND}) {
                Op put = from(w, top, c, fill(c), how, "");
                if (put != null && !given(put)) return op;
            }
        }
        return null;
    }

    /** Lava beside a cell. */
    private static boolean besideLava(World w, Cell n) {
        for (int i = 1; i <= 4; i++) if (at(w, n.add(N6[i][0], 0, N6[i][2])).lava()) return true;
        return false;
    }

    /** The sources running lava comes from, wherever they are. */
    private Set<Cell> feeding(World w, Set<Cell> runs) {
        Set<Cell> seen = new HashSet<>(runs), out = new java.util.LinkedHashSet<>();
        ArrayDeque<Cell> q = new ArrayDeque<>(runs);
        while (!q.isEmpty() && seen.size() < 1500) {
            Cell c = q.poll();
            for (int i = 1; i < 6; i++) {
                Cell n = c.add(N6[i][0], N6[i][1], N6[i][2]);
                Kind k = at(w, n);
                if (!k.lava() || !seen.add(n)) continue;
                if (k == Kind.LAVA) out.add(n); else q.add(n);
            }
        }
        return out;
    }

    /** Lava or fire on a player standing in c, or lava running up to it. */
    public static boolean danger(World w, Cell c) {
        for (int h = 0; h <= 1; h++) {
            Kind k = at(w, c.add(0, h, 0));
            if (k.lava() || k == Kind.FIRE) return true;
            for (int i = 1; i <= 4; i++) if (at(w, c.add(N6[i][0], h, N6[i][2])) == Kind.FLOW) return true;
        }
        return false;
    }

    /** The first step to the nearest safe place, through lava if need be (the player stands in it, or is about to). */
    private Op escape(World w, Cell here) {
        Cell n = refuge(w, here, c -> standable(w, c), c -> given(new Op(Do.WALK, c, null, null, false, AWAY)));
        return n == null ? null : new Op(Do.WALK, n, null, null, false, AWAY);
    }

    /** The first step to the nearest cell that is {@code safe}, or null; a step {@code given} up is not taken. Through lava or fire only
     *  if the player is in it already or there is no other way. */
    static Cell refuge(World w, Cell here, Predicate<Cell> safe, Predicate<Cell> given) {
        Cell dry = at(w, here).walk() && at(w, here.add(0, 1, 0)).walk() ? refuge(w, here, safe, given, Kind::walk) : null;
        return dry != null ? dry : refuge(w, here, safe, given, CellBuilder::passes);
    }

    private static Cell refuge(World w, Cell here, Predicate<Cell> safe, Predicate<Cell> given, Predicate<Kind> passes) {
        Set<Cell> seen = new HashSet<>(Set.of(here));
        Map<Cell, Cell> step = new LinkedHashMap<>();   // by which first step a cell is come to
        ArrayDeque<Cell> q = new ArrayDeque<>(List.of(here));
        while (!q.isEmpty() && seen.size() < 200) {
            Cell c = q.poll();
            for (int i = 1; i <= 4; i++) for (int dy : new int[] {0, 1, -1}) {
                Cell n = c.add(N6[i][0], dy, N6[i][2]);
                if (seen.contains(n) || !at(w, n.add(0, -1, 0)).full() || !passes.test(at(w, n)) || !passes.test(at(w, n.add(0, 1, 0)))) continue;
                if (dy == 1 && !passes.test(at(w, c.add(0, 2, 0))) || dy == -1 && !passes.test(at(w, n.add(0, 2, 0)))) continue;
                seen.add(n);
                q.add(n);
                Cell by = step.getOrDefault(c, n);
                if (given.test(by)) { q.removeLast(); seen.remove(n); continue; }
                step.put(n, by);
                if (safe.test(n)) return by;
            }
        }
        return null;
    }

    private static boolean passes(Kind k) { return k.walk() || k.lava() || k == Kind.FIRE; }

    /** The nearest place of the walkway, by a plain way, else any way at all. */
    private Op out(World w, Place here, List<Place> places, String why) {
        for (Place p : places) if (!p.here && (here.cell.y() < level ? p.cell.y() >= level : network.contains(p.cell))) { Op op = new Op(Do.WALK, p.cell, null, null, false, why); if (!given(op)) return op; }
        Cell best = null;
        for (Cell c : network) {
            Op op = new Op(Do.WALK, c, null, null, true, why);
            if (standable(w, c) && !given(op) && (best == null || d2(c, here.cell) < d2(best, here.cell))) best = c;
        }
        return best == null ? null : new Op(Do.WALK, best, null, null, true, why);
    }

    private static int d2(Cell a, Cell b) { return (a.x() - b.x()) * (a.x() - b.x()) + (a.y() - b.y()) * (a.y() - b.y()) + (a.z() - b.z()) * (a.z() - b.z()); }

    private Map<Cell, Want> left(World w, Map<Cell, Want> wants) {
        Map<Cell, Want> m = new LinkedHashMap<>();
        for (var e : wants.entrySet()) if (!ok(e.getValue(), at(w, e.getKey()))) m.put(e.getKey(), e.getValue());
        return m;
    }

    // ------------------------------------------------------------------------------------------------- places to stand

    /** A place to stand: the feet's exact position (its cell's middle, but for where the player is now). */
    record Place(Cell cell, double x, double y, double z, boolean here) {
        boolean inBody(Cell c) {
            return c.x() < x + 0.3 && c.x() + 1 > x - 0.3 && c.z() < z + 0.3 && c.z() + 1 > z - 0.3 && c.y() < y + 1.8 && c.y() + 1 > y;
        }
        /** The blocks under the feet. */
        boolean under(Cell c) {
            return c.x() < x + 0.3 && c.x() + 1 > x - 0.3 && c.z() < z + 0.3 && c.z() + 1 > z - 0.3 && c.y() == Math.floor(y - 0.01) ;
        }
    }

    /** Where the player is, the middle of that cell, then every place it can walk to (steps of one up or down, never beside lava or fire), nearest first. */
    private List<Place> places(World w, double px, double py, double pz) {
        Cell here = new Cell((int) Math.floor(px), (int) Math.floor(py + 0.01), (int) Math.floor(pz));
        List<Place> out = new ArrayList<>();
        out.add(new Place(here, px, py, pz, true));
        // the middle of the cell it is in: a walk may end at the edge, with the body still in the cell where a block is to go
        if (Math.max(Math.abs(px - here.x() - 0.5), Math.abs(pz - here.z() - 0.5)) > 0.15 && here.y() >= level && standable(w, here)) out.add(new Place(here, here.x() + 0.5, here.y(), here.z() + 0.5, false));
        Set<Cell> seen = new HashSet<>(Set.of(here));
        ArrayDeque<Cell> q = new ArrayDeque<>(List.of(here));
        while (!q.isEmpty() && out.size() < 400) {
            Cell c = q.poll();
            for (int i = 1; i <= 4; i++) for (int dy : new int[] {0, 1, -1}) {
                Cell n = c.add(N6[i][0], dy, N6[i][2]);
                if (seen.contains(n) || Math.abs(n.x() - here.x()) > 14 || Math.abs(n.z() - here.z()) > 14 || !standable(w, n)) continue;
                if (dy == 1 && !at(w, c.add(0, 2, 0)).walk() || dy == -1 && !at(w, n.add(0, 2, 0)).walk()) continue;
                seen.add(n);
                q.add(n);
                if (n.y() < level || stairs != null && n.y() > level + 1) continue;
                out.add(new Place(n, n.x() + 0.5, n.y(), n.z() + 0.5, false));
            }
        }
        return out;
    }

    static boolean standable(World w, Cell c) {
        if (!at(w, c).walk() || !at(w, c.add(0, 1, 0)).walk() || !at(w, c.add(0, -1, 0)).full()) return false;
        for (int dy = -1; dy <= 1; dy++) for (int i = 1; i <= 4; i++) {
            Kind k = at(w, c.add(N6[i][0], dy, N6[i][2]));
            if (k.lava() || k == Kind.FIRE) return false;
        }
        return true;
    }

    // ------------------------------------------------------------------------------------------------------ operations

    /** How an operation can be done: a face in sight, after digging away what hides it, or through what hides it. */
    private static final int SEEN = 0, DIG = 1, BLIND = 2;

    private Op work(World w, Map<Cell, Want> left, List<Place> places, Set<Cell> from, String why) {
        for (int how = SEEN; how <= BLIND; how++) for (Place p : places) {
            if (!from.isEmpty() && !from.contains(p.cell)) continue;
            for (var e : left.entrySet()) {
                Op op = from(w, p, e.getKey(), e.getValue(), how, why);
                if (op == null || given(op)) continue;
                if (p.here) return op;
                Op walk = new Op(Do.WALK, p.cell, null, null, false, why);
                if (!given(walk)) return walk;
                break;
            }
        }
        return null;
    }

    private Op from(World w, Place p, Cell c, Want want, int how, String why) {
        double ex = p.x, ey = p.y + EYE, ez = p.z;
        if (dist(ex, ey, ez, c.x() + 0.5, c.y() + 0.5, c.z() + 0.5) > REACH + 0.5) return null;
        Kind k = at(w, c);
        if (k == Kind.PORTAL || k == Kind.UNKNOWN || k == Kind.FLOW && want == Want.AIR) return null;
        // to be emptied of lava or water: filled first, dug out after
        boolean place = want != Want.AIR ? k.open() : k.lava() || k == Kind.WATER;
        if (!place) return k == Kind.FIXED ? null : dig(w, p, c, how, why, k);
        if (p.inBody(c)) return null;
        for (int[] d : N6) {
            Cell n = c.add(d[0], d[1], d[2]);
            if (!at(w, n).full()) continue;
            // the face of n towards c, and the eye on that side of it
            double fx = c.x() + 0.5 + d[0] * 0.5, fy = c.y() + 0.5 + d[1] * 0.5, fz = c.z() + 0.5 + d[2] * 0.5;
            if (dist(ex, ey, ez, fx, fy, fz) > REACH) continue;
            boolean facing = (ex - fx) * -d[0] + (ey - fy) * -d[1] + (ez - fz) * -d[2] > 0.05;
            Cell hid = facing ? blocker(w, ex, ey, ez, fx - d[0] * 0.02, fy - d[1] * 0.02, fz - d[2] * 0.02, null) : n;
            Want put = want == Want.AIR ? Want.SOLID : want;
            if (how == SEEN && hid == null) return new Op(Do.PLACE, c, n, put, false, why);
            if (how == DIG && facing && hid != null && diggable(w, p, hid)) return new Op(Do.BREAK, hid, null, null, false, why + ", in the way");
            if (how == BLIND && hid != null) return new Op(Do.PLACE, c, n, put, true, why);
        }
        return null;
    }

    private Op dig(World w, Place p, Cell c, int how, String why, Kind k) {
        if (p.under(c) || k != Kind.FIRE && (besideLava(w, c) || at(w, c.add(0, 1, 0)).lava())) return null;   // (it would run in: that lava first)
        double ex = p.x, ey = p.y + EYE, ez = p.z, cx = c.x() + 0.5, cy = c.y() + 0.5, cz = c.z() + 0.5;
        if (dist(ex, ey, ez, cx, cy, cz) > REACH) return null;
        Cell hid = blocker(w, ex, ey, ez, cx, cy, cz, c);
        if (how == SEEN && hid == null) return new Op(Do.BREAK, c, null, null, false, why);
        if (how == DIG && hid != null && diggable(w, p, hid)) return new Op(Do.BREAK, hid, null, null, false, why + ", in the way");
        if (how == BLIND && hid != null) return new Op(Do.BREAK, c, null, null, true, why);
        return null;
    }

    /** May be dug away for a view: not something wanted as it is, not under the feet, no lava beside it. */
    private boolean diggable(World w, Place p, Cell c) {
        Kind k = at(w, c);
        if (k != Kind.WEAK && k != Kind.STRONG && k != Kind.OTHER || p.under(c)) return false;
        Want l = last.get(c);
        if (l != null && ok(l, k)) return false;
        Want n = now.get(c);
        if (n != null && ok(n, k)) return false;
        for (int[] d : N6) if (at(w, c.add(d[0], d[1], d[2])).lava()) return false;
        return true;
    }

    /** The first cell on the way from the eye to a point that the crosshair would stop at ({@code end} itself does not count). */
    static Cell blocker(World w, double x, double y, double z, double tx, double ty, double tz, Cell end) {
        double dx = tx - x, dy = ty - y, dz = tz - z;
        int cx = (int) Math.floor(x), cy = (int) Math.floor(y), cz = (int) Math.floor(z);
        int gx = (int) Math.floor(tx), gy = (int) Math.floor(ty), gz = (int) Math.floor(tz);
        int sx = dx > 0 ? 1 : -1, sy = dy > 0 ? 1 : -1, sz = dz > 0 ? 1 : -1;
        double ax = dx == 0 ? 1e9 : ((sx > 0 ? cx + 1 : cx) - x) / dx, ay = dy == 0 ? 1e9 : ((sy > 0 ? cy + 1 : cy) - y) / dy, az = dz == 0 ? 1e9 : ((sz > 0 ? cz + 1 : cz) - z) / dz;
        double bx = dx == 0 ? 1e9 : sx / dx, by = dy == 0 ? 1e9 : sy / dy, bz = dz == 0 ? 1e9 : sz / dz;
        for (int i = 0; i < 64; i++) {
            if (end != null && cx == end.x() && cy == end.y() && cz == end.z()) return null;
            Kind k = w.at(cx, cy, cz);
            if (!(k == Kind.AIR || k.lava() || k == Kind.WATER)) return new Cell(cx, cy, cz);
            if (cx == gx && cy == gy && cz == gz) return null;
            if (ax <= ay && ax <= az) { cx += sx; ax += bx; }
            else if (ay <= az) { cy += sy; ay += by; }
            else { cz += sz; az += bz; }
        }
        return null;
    }

    static double dist(double x, double y, double z, double a, double b, double c) {
        return Math.sqrt((x - a) * (x - a) + (y - b) * (y - b) + (z - c) * (z - c));
    }
}
