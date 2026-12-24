package mcb.gather;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import mcb.gather.CellBuilder.Kind;
import mcb.gather.CellBuilder.Place;
import mcb.gather.CellBuilder.World;
import mcb.gather.PortalPlan.Cell;
import mcb.gather.PortalPlan.Stage;
import mcb.gather.PortalPlan.Want;

/**
 * Makes obsidian of a lava pool with one water bucket and mines it, one operation at a time: asked with the world as it is
 * now, it says what to do next. No game: the client does the operations (overworld only: water does not stay in the Nether).
 *
 * <p>How, and why so:
 * <ol>
 * <li><b>Flood.</b> From two or more blocks back, water on the bank beside the pool. It runs over the lava and turns the
 *     top layer to obsidian 7 blocks round. Then it is scooped up again: running water carries the player off (1.4 blocks/s)
 *     and the drops with it, out over lava that is not covered yet, so nothing is dug while water runs at the feet's height.
 * <li><b>Dry</b> cells first: obsidian on solid ground, with no lava touching the hole. The drop lies in the hole.
 * <li><b>A wet pit</b> for the rest: most of a pool has more lava under the obsidian, and a hole into it burns the drop. So the
 *     water goes <i>into</i> a hole in the obsidian layer, one lower than the bank the player stands on, and only obsidian
 *     beside that pit is dug. The water is in the new hole 5 ticks after it opens (lava needs 30, and a drop some 15 to fall
 *     that far) and turns what lava is under and beside it to obsidian: each hole gets its own floor and walls. The water
 *     can't get out of the pit, so it pushes neither the player nor a drop out of it, and never comes to the feet.
 * <li><b>Collect.</b> The water is scooped up, the pit runs dry, and the player steps down onto its new obsidian floor. Nothing is dug
 *     that can't be got at so; if the pool lies two or more below its bank, steps are put down first (that takes blocks).
 * </ol>
 * Mining dry from the edge alone would lose nearly every drop of a deep pool; mining under water that runs over the
 * surface gives them to the current. At most the first hole of a pit over deep lava costs its drop (when no dry cell and
 * no hole is there to start from).
 *
 * <p>The player only stands where no open lava is beside it at any height it could step or fall to, never on a block that is
 * dug, two or more from a hole that opens onto lava, and away from lava falls. Water is only poured where it can be scooped
 * up from the same place.
 */
public final class ObsidianMaker {
    public interface View extends World {
        /** A water source (what runs is {@link Kind#WATER} too, but no bucket takes it). */
        boolean source(int x, int y, int z);
        /** The cells obsidian items lie (or float) in, one entry for each single item. */
        List<Cell> drops();
    }

    /** POUR: use the water bucket, looking at (ax, ay, az), a point on {@code against}'s face towards {@code cell}, which gets
     *  the water. SCOOP: use the empty bucket, looking at that point in {@code cell}. (BucketItem.use casts its own ray from
     *  the player's look, so for these two the look is what counts, not a made-up hit.) REFILL: fetch water, then ask again. */
    public enum Do { WALK, POUR, SCOOP, PLACE, BREAK, WAIT, REFILL, DONE, STUCK }

    /** {@code ticks}: how long to WAIT. BREAK: (ax, ay, az) is a point of the block in sight; obsidian takes 188 ticks. PLACE: any full
     *  block into {@code cell}, against {@code against}. WALK: by plain steps, no digging or bridging. WALK with {@code why} {@link CellBuilder#AWAY}: at once and straight. */
    public record Op(Do what, Cell cell, Cell against, double ax, double ay, double az, int ticks, String why) {
        @Override public String toString() { return what + (cell == null ? "" : " " + cell) + (against == null ? "" : " on " + against) + (what == Do.WAIT ? " " + ticks : "") + " [" + why + "]"; }
    }

    /**
     * A pool looked at: where to stand and pour first, and how many of its sources can be made and mined.
     * @param against the block to click, with (ax, ay, az) on its face
     */
    public record Site(boolean usable, int sources, Cell stand, Cell pour, Cell against, double ax, double ay, double az, String why) { }

    // Vanilla 26.2, from the bytecode:
    // - LiquidBlock.shouldSpreadLiquid (from onPlace and neighborChanged, so at once): lava with water above or at one of its 4
    //   sides turns to obsidian if a source, else to cobblestone. Water BELOW lava does nothing; lava that runs down into
    //   water turns the water to stone, a source too (LavaFluid.spreadTo): never under a lava fall.
    // - WaterFluid: a cell each 5 ticks (getTickDelay), 1 less each cell (getDropOff), so 7 cells from a source, 7 more after each
    //   drop; it goes towards a hole within 4 only (getSlopeFindDistance), and lava below counts as one
    //   (FlowingFluid.isWaterHole): over a pool it runs for the lava first. Scooped, it is gone at the same pace.
    // - LavaFluid, not in the Nether: a cell each 30 ticks (120 at times), 2 less each cell: 3 cells from a source or a fall.
    // - BucketItem.use: the ray ignores all fluids with a full bucket (so it goes through lava) and stops at sources only with an
    //   empty one (at lava too: LiquidBlock.pickupBlock would take it). The water goes to the cell before the face hit, and
    //   replaces what is there if it is replaceable, a lava source too. 4.5 from the eye (Attributes.BLOCK_INTERACTION_RANGE).
    // - Obsidian (hardness 50) with a diamond pickaxe (speed 8): 188 ticks (BlockBehaviour.getDestroyProgress). Player.getDestroySpeed:
    //   5 times that with the eyes in water or off the ground; water at the feet alone costs nothing.
    // - Block.popResource, ItemEntity: a drop starts in the middle half of its cell with 0.2 up and up to 0.1 sideways: it may
    //   leave the hole and come down a cell further. 0.04 gravity; picked up from 10 ticks on, by a player's box 1 wider and 0.5 higher and
    //   lower (Player.aiStep). A current gives an entity 0.014 a tick (Entity.updateFluidInteraction).
    static final int RUN = 7, WATER_TICKS = 5, FLOOD_TICKS = 45;
    private static final double REACH = CellBuilder.REACH, EYE = CellBuilder.EYE;
    private static final int[][] N6 = CellBuilder.N6;
    private static final int FAR = 18;

    /** The pool's cells: the top lava, and what became of it. */
    private final Set<Cell> pool;
    /** The water source out in the world, and whether it runs over the pool (else it is in a pit). */
    private Cell src;
    /** Where the water was last meant to be poured. */
    private Cell aimed;
    private boolean flood;
    private int flooded, drain, settle, ops, floods;
    /** What was wet when the water was scooped. */
    private final Set<Cell> wet = new HashSet<>();
    /** The cell given to BREAK last, until it is seen open. */
    private Cell digging;
    private final Set<Cell> poured = new HashSet<>();
    private final Map<String, Integer> failed = new HashMap<>();
    private CellBuilder springs;
    /** The last walk, and the places it got to and found itself no better off (from the block's middle one sees what one does not from
     *  its edge), by when: not gone to again for a while. */
    private Op goal;
    private final Map<Cell, Integer> stale = new HashMap<>();
    /** Times in a row there was no way to the water. */
    private int noScoop;
    /** Where the player was first: it does not cut itself off from there. */
    private Cell home;
    /** How often it was sent where since it last dug, poured, scooped or got something: the sixth time to the same place is no use. */
    private final Map<Cell, Integer> visits = new HashMap<>();
    /** Since then: the walks that failed were tried once more, and how often it waited for running water before giving up. */
    private boolean forgiven;
    private int runoff, wantedLast = -1;
    /** Where the bucket's water was when a block took its place (ice, or stone if lava ran onto it). */
    private Cell iced;
    /** Obsidian dug, and how much that was when water was last put into a pit's cell. */
    private int digs;
    private final Map<Cell, Integer> pits = new HashMap<>();

    /** @param sources the lava source cells with nothing solid over them (others do no harm) */
    public ObsidianMaker(Collection<Cell> sources) { pool = new LinkedHashSet<>(sources); }

    /** The client did {@code op} and it did not take (the block is still there, the bucket as before, the player not there). */
    public void failed(Op op) { failed.merge(key(op), 1, Integer::sum); }

    private static String key(Op op) { return op.what + " " + op.cell + " " + op.against; }

    private boolean given(Op op) { return failed.getOrDefault(key(op), 0) >= 3 || op.what == Do.WALK && stale.getOrDefault(op.cell, -99) > ops - 12; }

    private static Kind at(World w, Cell c) { return CellBuilder.at(w, c); }

    private static Op op(Do what, Cell c, String why) { return new Op(what, c, null, 0, 0, 0, 0, why); }

    private static Op waits(int ticks, String why) { return new Op(Do.WAIT, null, null, 0, 0, 0, ticks, why); }

    private static Cell side(Cell c, int i) { return c.add(N6[i][0], N6[i][1], N6[i][2]); }   // (1..4: the sides)

    private static Cell up(Cell c) { return c.add(0, 1, 0); }

    private static Cell down(Cell c) { return c.add(0, -1, 0); }

    // ------------------------------------------------------------------------------------------------------- what next

    /**
     * The next operation.
     * @param wanted obsidian still wanted in the inventory (what lies about does not count as had)
     * @param full the bucket has water in it
     * @param refill there is a water source known to go to
     */
    public Op next(View w, double px, double py, double pz, int wanted, boolean full, boolean refill) {
        if (wanted != wantedLast) moved();
        wantedLast = wanted;
        Op was = goal;
        goal = null;
        Cell at = new Cell((int) Math.floor(px), (int) Math.floor(py + 0.01), (int) Math.floor(pz));
        for (int i = 0; ; i++) {
            Op o = decide(w, px, py, pz, wanted, full, refill);
            if (o.what == Do.STUCK || o.what == Do.REFILL) {
                if (ops > 6000) return o;
                Op l = notYet(w, at, o);
                if (l != null) return l;
                if (o.what == Do.REFILL || forgiven || failed.isEmpty() && stale.isEmpty()) return o;
                // (three walks that failed may have been one bad moment: once more before giving up)
                forgiven = true;
                failed.keySet().removeIf(k -> k.startsWith(Do.WALK + " ") || k.startsWith("take "));
                stale.clear();
                visits.clear();
                continue;
            }
            if (o.what == Do.POUR) aimed = o.cell;
            if (o.what != Do.WALK && o.what != Do.WAIT) visits.clear();
            if (o.what != Do.WALK || o.why.equals(CellBuilder.AWAY)) return o;
            // (it came here to do something and has something else in mind now: the same as nothing. A drop is got on the way)
            if (was != null && at.equals(was.cell) && (o.why.equals(was.why) || !was.why.startsWith("for the drop"))) stale.put(at, ops);
            was = null;
            Cell hop = hop(w, at, o.cell);
            Op h = hop == null ? o : op(Do.WALK, hop, o.why);
            if (given(h)) h = o;
            if (i > 50 || visits.merge(h.cell, 1, Integer::sum) <= 5) { goal = o; return h; }
            for (int j = 0; j < 3; j++) failed(h);
        }
    }

    /** Something was got done. */
    private void moved() { visits.clear(); forgiven = false; runoff = 0; }

    /** Before the end: what water still runs over the pool or round the player is waited for, it may hide a way or a drop. */
    private Op notYet(View w, Cell here, Op end) {
        if (runoff >= 30 || end.what == Do.REFILL && w.drops().isEmpty()) return null;
        Set<Cell> l = new HashSet<>();
        for (Cell c : pool) { l.add(c); l.add(up(c)); }
        for (int dx = -4; dx <= 4; dx++) for (int dy = -1; dy <= 1; dy++) for (int dz = -4; dz <= 4; dz++) l.add(here.add(dx, dy, dz));
        l.removeIf(q -> at(w, q) != Kind.WATER || w.source(q.x(), q.y(), q.z()));
        if (l.isEmpty()) return null;
        runoff++;
        failed.keySet().removeIf(k -> k.startsWith("take "));
        return waits(WATER_TICKS, "water running off");
    }

    private Op decide(View w, double px, double py, double pz, int wanted, boolean full, boolean refill) {
        if (++ops > 6000) return op(Do.STUCK, null, "6000 operations and " + wanted + " still wanted");
        Place here = new Place(new Cell((int) Math.floor(px), (int) Math.floor(py + 0.01), (int) Math.floor(pz)), px, py, pz, true);
        if (CellBuilder.danger(w, here.cell())) {
            Cell n = CellBuilder.refuge(w, here.cell(), c -> safe(w, c), c -> given(op(Do.WALK, c, null)));
            if (n != null) return op(Do.WALK, n, CellBuilder.AWAY);
        }
        if (home == null) home = here.cell();
        water(w, here.cell(), full);
        boolean broke = digging != null && at(w, digging) != Kind.OBSIDIAN;
        if (broke) { digs++; settle = 1; digging = null; moved(); }
        if (!full && src == null && iced != null) { Op b = thaw(w, here); if (b != null) return b; }
        if (wanted <= 0) {
            Op s = src == null ? null : scoop(w, here);
            return s != null ? s : op(Do.DONE, null, "nothing more wanted" + (src == null ? "" : ", the water at " + src + " is out of reach"));
        }
        if (src != null && flood) {
            if (flooded < FLOOD_TICKS && at(w, here.cell()) != Kind.WATER) { flooded += WATER_TICKS; return waits(WATER_TICKS, "water running over the pool"); }
            Op s = scoop(w, here);
            if (s != null) return s;
        }
        // a hole just dug onto lava: water into it before anything runs in, or the drop falls that far
        if (full && broke) for (Cell c : List.copyOf(pool)) if (hole(w, c) && lavaAt(w, c)) {
            Op p = pour(w, here, c, "into the new hole");
            if (p != null && pit(w, c, new HashSet<>()) != null) return p;
        }
        if (drain > 0) {
            wet.removeIf(c -> at(w, c) != Kind.WATER);
            if (!wet.isEmpty()) { drain--; return waits(WATER_TICKS, "water running off"); }
            drain = 0;
        }
        List<Cell> drops = new ArrayList<>(w.drops());
        drops.removeIf(c -> failed.getOrDefault("take " + c, 0) >= 2);
        // (the last drop may not be there yet to be counted)
        if (settle > 0 && drops.size() + 1 >= wanted) { settle = 0; return waits(6, "for the drop"); }
        Map<Cell, Integer> dist = new HashMap<>();
        List<Place> places = places(w, here, false, dist);
        List<Fall> hot = falls(w);
        if (drops.size() >= wanted) {
            Op c = collect(w, here, places, drops);
            if (c != null) return c;
        }
        if (src != null) {
            Op d = dig(w, places, dist, hot, wetTargets(w, dist.keySet()), drops, true);
            if (d != null) return d;
            Op s = scoop(w, here);
            if (s != null) return s;
        }
        Op d = dig(w, places, dist, hot, dryTargets(w, dist.keySet()), drops, false);
        if (d != null) return d;
        if (!drops.isEmpty()) {
            Op c = collect(w, here, places, drops);
            if (c != null) return c;
        }
        if (full) {
            int stock = 0;
            Set<Cell> near = new HashSet<>();   // (what can be dug from somewhere, now or once it is obsidian)
            for (Cell c : pool) if (at(w, up(c)).walk() && (at(w, c) == Kind.OBSIDIAN || at(w, c) == Kind.LAVA) && !hot(hot, c))
                for (Place p : places) if (p.cell().y() > c.y() && !p.under(c) && stands(w, p) && !hot(hot, p.cell()) && seeBlock(w, p, c) != null) { near.add(c); if (at(w, c) == Kind.OBSIDIAN) stock++; break; }
            Op f = stock >= wanted + 2 ? null : flood(w, here, places, dist, hot);
            if (f == null) f = openPit(w, reach(w, here), drops, places, dist, hot, near);
            if (f == null) f = flood(w, here, places, dist, hot);
            if (f == null) f = steps(w, places, dist, hot);
            if (f == null) f = plug(w, here, hot);
            if (f != null) return f;
        } else return refill && !given(op(Do.REFILL, null, null)) ? op(Do.REFILL, null, src == null ? "the bucket is empty" : "the water at " + src + " is out of reach")
            : op(Do.STUCK, null, "no water: " + (src == null ? "the bucket is empty" : "the water at " + src + " is out of reach") + ", " + wanted + " still wanted");
        Site s = look(w, pool);
        return op(Do.STUCK, null, wanted + " still wanted: " + why(w, hot) + (s.usable || s.sources == 0 && s.why.startsWith("no open") ? "" : "; " + s.why) + (w.drops().isEmpty() ? "" : "; out of reach: " + w.drops().size() + " dropped"));
    }

    private String why(View w, List<Fall> hot) {
        int lava = 0, obs = 0;
        for (Cell c : pool) if (top(w, c)) { if (at(w, c) == Kind.LAVA) lava++; if (at(w, c) == Kind.OBSIDIAN) obs++; }
        if (lava + obs == 0) return "the pool is used up";
        return lava + " lava and " + obs + " obsidian left, but no safe place to pour from or dig from" + (hot.isEmpty() ? "" : " (lava falls at " + hot.get(0).cell + ")");
    }

    /** Where the bucket's water is. */
    private void water(View w, Cell here, boolean full) {
        if (full) { src = iced = null; return; }
        if (src != null && w.source(src.x(), src.y(), src.z())) return;
        Cell best = null, mid = src != null ? src : aimed != null ? aimed : here;
        for (int dx = -7; dx <= 7; dx++) for (int dy = -5; dy <= 5; dy++) for (int dz = -7; dz <= 7; dz++) {
            Cell c = mid.add(dx, dy, dz);
            if (at(w, c) == Kind.WATER && w.source(c.x(), c.y(), c.z()) && (best == null || d2(c, mid) < d2(best, mid))) best = c;
        }
        iced = best == null && src != null && at(w, src) == Kind.WEAK ? src : best == null ? iced : null;
        src = best;
        if (best == null) return;
        flood = !pool.contains(best);
        flooded = aimed == null ? FLOOD_TICKS : 0;   // (not poured by this: some water that lies about, to be had for an empty bucket)
        if (flood && aimed != null) { poured.add(best); poured.add(aimed); }
    }

    private static int d2(Cell a, Cell b) { return (a.x() - b.x()) * (a.x() - b.x()) + (a.y() - b.y()) * (a.y() - b.y()) + (a.z() - b.z()) * (a.z() - b.z()); }

    private Op scoop(View w, Place here) {
        for (Place p : places(w, here, true, new HashMap<>())) {
            double[] a = seeSource(w, p, src);
            if (a == null) continue;
            Op s = new Op(Do.SCOOP, src, null, a[0], a[1], a[2], 0, "the water back"), walk = op(Do.WALK, p.cell(), "to the water");
            // (never given up on for good, it is the only water: tried from elsewhere, then again)
            if (p.here() && given(s)) { failed.remove(key(s)); stale.put(p.cell(), ops); }
            if (given(walk)) continue;
            if (!p.here()) return walk;
            wet.clear();
            ArrayDeque<Cell> q = new ArrayDeque<>(List.of(src));
            while (!q.isEmpty() && wet.size() < 600) {
                Cell c = q.poll();
                if (at(w, c) == Kind.WATER && wet.add(c)) for (int i = 0; i < 5; i++) q.add(side(c, i));
            }
            drain = 24;
            noScoop = 0;
            return s;
        }
        return noScoop++ < 12 ? waits(20, "no way to the water now") : null;
    }

    /** In the cold the source turns to ice (ServerLevel.tickPrecipitation); that broken is water again (IceBlock.playerDestroy). Stone looks the same from
     *  here: then a block is dug for nothing. */
    private Op thaw(View w, Place here) {
        if (at(w, iced) != Kind.WEAK || !at(w, up(iced)).walk() || lavaAt(w, iced)) { iced = null; return null; }
        for (Place p : places(w, here, true, new HashMap<>())) {
            double[] a = p.under(iced) || !stands(w, p) ? null : seeBlock(w, p, iced);
            if (a == null) continue;
            Op b = new Op(Do.BREAK, iced, null, a[0], a[1], a[2], 0, "the water froze"), o = p.here() ? b : op(Do.WALK, p.cell(), "to the ice");
            if (!given(b) && !given(o)) return o;
        }
        return null;
    }

    // --------------------------------------------------------------------------------------------------------- the pool

    /** Not covered: water gets at it, a drop can be got out. */
    private static boolean top(World w, Cell c) { Kind k = at(w, up(c)); return k.walk() || k == Kind.WATER; }

    private static boolean hole(World w, Cell c) { Kind k = at(w, c); return (k == Kind.AIR || k == Kind.FLOW) && at(w, up(c)).walk(); }

    /** Lava touches the cell from below or beside. */
    private static boolean lavaAt(World w, Cell c) {
        for (int i = 0; i < 5; i++) if (at(w, side(c, i)).lava()) return true;
        return false;
    }

    /** Lava running above the top of the pool: falls, and what they spread. */
    private List<Fall> falls(World w) {
        int[] b = {1 << 30, 1 << 30, 1 << 30, -1 << 30, -1 << 30, -1 << 30};
        for (Cell c : pool) {
            b[0] = Math.min(b[0], c.x() - 5); b[1] = Math.min(b[1], c.y() + 1); b[2] = Math.min(b[2], c.z() - 5);
            b[3] = Math.max(b[3], c.x() + 5); b[4] = Math.max(b[4], c.y() + 6); b[5] = Math.max(b[5], c.z() + 5);
        }
        List<Fall> out = new ArrayList<>();
        for (int x = b[0]; x <= b[3]; x++) for (int z = b[2]; z <= b[5]; z++) for (int y = b[1]; y <= b[4]; y++) if (w.at(x, y, z) == Kind.FLOW) out.add(new Fall(new Cell(x, y, z), w.at(x, y + 1, z).lava() ? 5 : 2));
        return out;
    }

    /** Running lava, and how near is too near: a fall runs 3 cells from where it lands, what lies spread out no further than it is
     *  (but a cell or two once something under or beside it changes). */
    private record Fall(Cell cell, int near) { }

    private static boolean hot(List<Fall> falls, Cell c) {
        for (Fall f : falls) if (f.cell.y() >= c.y() && Math.abs(f.cell.x() - c.x()) + Math.abs(f.cell.z() - c.z()) <= f.near) return true;
        return false;
    }

    private static boolean near(List<Fall> falls, Cell c, int d) {
        for (Fall f : falls) if (f.cell.y() >= c.y() && Math.abs(f.cell.x() - c.x()) + Math.abs(f.cell.z() - c.z()) <= d) return true;
        return false;
    }

    /** The cells water poured into {@code s} gets to (how far it runs, not which way it picks), and the lava it turns, added to {@code hits}. */
    private static Map<Cell, Integer> run(World w, Cell s, Set<Cell> hits) {
        Map<Cell, Integer> m = new LinkedHashMap<>();
        ArrayDeque<Cell> q = new ArrayDeque<>();
        m.put(s, 0);
        q.add(s);
        while (!q.isEmpty() && m.size() < 700) {
            Cell c = q.poll(), b = down(c);
            int d = m.get(c);
            Kind k = at(w, b);
            if (k == Kind.LAVA) hits.add(b);
            if (k.walk()) { if (m.getOrDefault(b, 99) > 0) { m.put(b, 0); q.add(b); } continue; }   // (it falls, and starts anew)
            for (int i = 1; i <= 4; i++) {
                Cell n = side(c, i);
                Kind e = at(w, n);
                if (e == Kind.LAVA) hits.add(n);
                if (e.walk() && d < RUN && m.getOrDefault(n, 99) > d + 1) { m.put(n, d + 1); q.add(n); }
            }
        }
        return m;
    }

    /** A pour onto the bank: seen from {@code from}. */
    private record Pour(Cell cell, Cell against, double[] aim, Place from, Set<Cell> hits, double cost) { }

    /**
     * The best place to flood the pool from. The player two or more away and, best, where the water comes late or not at all; not near
     * lava falls (water would only pile them up, and they turn the water to stone).
     */
    private static Pour bank(World w, Collection<Cell> cells, List<Place> places, Map<Cell, Integer> dist, List<Fall> hot, java.util.function.Predicate<Op> not) {
        Set<Cell> spots = new LinkedHashSet<>();
        for (Cell c : cells) if (at(w, c) == Kind.LAVA && at(w, up(c)).walk())
            for (int dy = 1; dy <= 5; dy++) for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
                Cell s = c.add(dx, dy, dz);
                if (at(w, s) == Kind.AIR && at(w, down(s)).full()) spots.add(s);
            }
        List<Pour> l = new ArrayList<>();
        for (Cell s : spots) {
            if (hot(hot, s)) continue;
            Set<Cell> hits = new LinkedHashSet<>();
            Map<Cell, Integer> run = run(w, s, hits);
            hits.retainAll(cells instanceof Set<Cell> t ? t : new HashSet<>(cells));
            int first = 9;   // (from further off it may run another way: it takes the nearest drop)
            for (Cell h : hits) first = Math.min(first, run.getOrDefault(up(h), 9));
            if (!hits.isEmpty()) l.add(new Pour(s, down(s), null, null, hits, first - Math.min(24, hits.size())));
        }
        l.sort(Comparator.comparingDouble(Pour::cost));
        Pour best = null;
        for (Pour t : l.subList(0, Math.min(60, l.size()))) {
            if (best != null && t.cost - 3 >= best.cost) break;
            Map<Cell, Integer> run = null;
            for (Place p : places) {
                int far = Math.abs(p.cell().x() - t.cell.x()) + Math.abs(p.cell().z() - t.cell.z());
                if (far < 2 || far > 5 || p.here() && !safe(w, p.cell()) || hot(hot, p.cell())) continue;
                double[] a = seeFace(w, p, t.cell, t.against);
                if (a == null || seeSource(w, p, t.cell) == null) continue;
                Op pour = new Op(Do.POUR, t.cell, t.against, a[0], a[1], a[2], 0, "water over the pool");
                if (not.test(pour) || !p.here() && not.test(op(Do.WALK, p.cell(), null))) continue;
                if (run == null) run = run(w, t.cell, new HashSet<>());
                double c = t.cost - 0.6 * Math.min(5, run.getOrDefault(p.cell(), 9)) + 0.15 * dist.getOrDefault(p.cell(), 0) + (p.here() ? 0 : 0.5);
                if (best == null || c < best.cost) best = new Pour(t.cell, t.against, a, p, t.hits, c);
            }
        }
        return best;
    }

    private Op flood(View w, Place here, List<Place> places, Map<Cell, Integer> dist, List<Fall> hot) {
        if (floods >= 24) return null;
        Pour b = bank(w, pool, places, dist, hot, o -> given(o) || o.what == Do.POUR && poured.contains(o.cell));
        if (b == null) {   // not one it can walk to by plain steps: the walker may know a way
            Site s = look(w, pool);
            if (!s.usable || s.stand.equals(here.cell()) || poured.contains(s.pour)) return null;
            Op walk = op(Do.WALK, s.stand, "to the pool");
            if (given(walk)) return null;
            for (Place p : places) if (p.cell().equals(s.stand)) return null;
            return walk;
        }
        if (!b.from.here()) return op(Do.WALK, b.from.cell(), "to pour from");
        floods++;
        return new Op(Do.POUR, b.cell, b.against, b.aim[0], b.aim[1], b.aim[2], 0, "water over the pool, " + b.hits.size() + " lava");
    }

    /**
     * Looks at a pool: its lava source cells near the surface or a cave's floor (all of about 16 blocks round, the top ones at least).
     * {@code stand} may need a way found to it; {@code sources} is how many can be turned and dug from safe places. Not usable if lava runs
     * above it, however many that are: no distance from a fall was found to be safe.
     */
    public static Site look(World w, Collection<Cell> sources) {
        Set<Cell> cells = new LinkedHashSet<>(), all = new LinkedHashSet<>();
        for (Cell c : sources) if (at(w, c) == Kind.LAVA && at(w, up(c)).walk()) cells.add(c);
        if (cells.isEmpty()) return new Site(false, 0, null, null, null, 0, 0, 0, "no open lava source");
        List<Fall> hot = new ObsidianMaker(cells).falls(w);
        Map<Cell, Kind> now = new HashMap<>();
        World then = (x, y, z) -> { Kind k = now.get(new Cell(x, y, z)); return k != null ? k : w.at(x, y, z); };
        Pour first = null;
        List<Place> stands = List.of();
        for (int i = 0; i < 4 && all.size() < 24; i++) {
            stands = stands(then, cells);
            Pour b = bank(then, cells, stands, Map.of(), hot, o -> false);
            if (b == null) break;
            if (first == null) first = b;
            for (Cell c : b.hits) if (!hot(hot, c)) all.add(c);
            for (Cell c : b.hits) now.put(c, Kind.OBSIDIAN);
        }
        if (first == null) return new Site(false, 0, null, null, null, 0, 0, 0, stands.isEmpty() ? "no safe place to stand beside it" : hot.isEmpty() ? "no place to pour from" : "no place to pour from, lava falls at " + hot.get(0).cell);
        int n = 0;
        // (the drops are to be got at too: from the bank down onto it, or by steps put there)
        Map<Cell, Integer> dist = new HashMap<>();
        List<Place> reached = places(then, first.from, true, dist);
        boolean steps = new ObsidianMaker(all).steps(then, reached, dist, hot) != null;
        List<Place> from = new ArrayList<>(stands);
        for (Cell c : all) if (safe(then, up(c)) && (steps || dist.containsKey(up(c)))) from.add(mid(up(c)));
        for (Cell c : all) if (steps || access(dist.keySet(), c)) for (Place p : from) if (p.cell().y() > c.y() && !p.under(c) && !hot(hot, p.cell()) && seeBlock(then, p, c) != null) { n++; break; }
        // (it moves again when the water is taken back: in made-up pools about one in a hundred ended in it, with every fall eight cells off too)
        return new Site(n > 0 && hot.isEmpty(), n, first.from.cell(), first.cell, first.against, first.aim[0], first.aim[1], first.aim[2], !hot.isEmpty() ? "lava falls at " + hot.get(0).cell : n > 0 ? n + " of " + cells.size() + " open sources" : "none of it can be dug from a safe place");
    }

    /** Every safe place about the cells, reached or not. */
    private static List<Place> stands(World w, Set<Cell> cells) {
        Set<Cell> seen = new LinkedHashSet<>();
        for (Cell c : cells) for (int dy = 1; dy <= 4; dy++) for (int dx = -5; dx <= 5; dx++) for (int dz = -5; dz <= 5; dz++) seen.add(c.add(dx, dy, dz));
        List<Place> l = new ArrayList<>();
        for (Cell c : seen) if (safe(w, c)) l.add(mid(c));
        return l;
    }

    // ---------------------------------------------------------------------------------------------------------- digging

    /** Obsidian on solid ground with no lava at any side of the hole, nor open lava a drop could hop into. */
    private Map<Cell, Double> dryTargets(View w, Set<Cell> feet) {
        Map<Cell, Double> m = new LinkedHashMap<>();
        for (Cell c : pool) if (at(w, c) == Kind.OBSIDIAN && at(w, up(c)).walk() && at(w, down(c)).full() && !lavaAt(w, c) && openLava(w, c) == 0 && access(feet, c)) m.put(c, 0.0);
        return m;
    }

    /** One can step down into the hole, from the top of a block beside it or from a hole beside it, and so back up. */
    private static boolean access(Set<Cell> feet, Cell c) {
        for (int i = 1; i <= 4; i++) if (feet.contains(side(c, i)) || feet.contains(up(side(c, i)))) return true;
        return false;
    }

    /** Lava round the cell that a drop from it could come down on. */
    private static int openLava(World w, Cell c) {
        int n = 0;
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
            Cell q = c.add(dx, 0, dz);
            for (int i = 0; i < 4 && !at(w, q).full() && !at(w, q).lava(); i++) q = down(q);
            if ((dx != 0 || dz != 0) && at(w, q).lava()) n++;
        }
        return n;
    }

    /** Obsidian beside the pit's water, where the water will come in: not further than it runs, and with nowhere for it to go from there. */
    private Map<Cell, Double> wetTargets(View w, Set<Cell> feet) {
        Map<Cell, Double> m = new LinkedHashMap<>();
        Map<Cell, Integer> d = new LinkedHashMap<>();
        ArrayDeque<Cell> q = new ArrayDeque<>(List.of(src));
        d.put(src, 0);
        while (!q.isEmpty()) {
            Cell c = q.poll();
            if (d.get(c) >= RUN - 1) continue;
            for (int i = 1; i <= 4; i++) {
                Cell n = side(c, i);
                Kind k = at(w, n);
                if (k == Kind.WATER && !d.containsKey(n)) { d.put(n, d.get(c) + 1); q.add(n); }
                if (k == Kind.OBSIDIAN && pool.contains(n) && at(w, up(n)).walk() && holds(w, n)) m.merge(n, 0.2 * d.get(c) + 1.5 * openLava(w, n), Math::min);
            }
        }
        boolean in = false;
        for (Cell c : d.keySet()) in |= access(feet, c);
        if (!in) m.keySet().removeIf(c -> !access(feet, c));
        return m;
    }

    /** Water in the cell stays there: ground (or lava, which it turns) under it and round it. */
    private static boolean holds(World w, Cell c) {
        for (int i = 0; i < 5; i++) { Kind k = at(w, side(c, i)); if (!k.full() && !k.lava() && k != Kind.WATER) return false; }
        return true;
    }

    private Op dig(View w, List<Place> places, Map<Cell, Integer> dist, List<Fall> hot, Map<Cell, Double> targets, List<Cell> drops, boolean wet) {
        Set<Cell> reached = null;
        for (int i = 0; i < 20; i++) {
            Cell[] of = new Cell[1];
            Op o = dig(w, places, dist, hot, targets, wet, of);
            if (o == null) return null;
            if (reached == null) reached = reach(w, places.get(0));
            if (keepsWays(w, places.get(0), reached, of[0], drops)) {
                if (o.what == Do.BREAK) digging = o.cell;
                return o;
            }
            targets.remove(of[0]);
        }
        return null;
    }

    private static Set<Cell> reach(World w, Place here) {
        Map<Cell, Integer> d = new HashMap<>();
        places(w, here, true, d);
        return d.keySet();
    }

    /** With the block gone one still gets to the hole, to the drops that lie about and to where one came from (its top may be the only
     *  step between a high bank and the holes). */
    private boolean keepsWays(World w, Place here, Set<Cell> reached, Cell c, List<Cell> drops) {
        Set<Cell> then = reach((x, y, z) -> {
            Kind k = w.at(x, y, z);
            int d = Math.abs(x - c.x()) + Math.abs(y - c.y()) + Math.abs(z - c.z());
            return d == 0 ? Kind.AIR : d == 1 && k.lava() ? Kind.OBSIDIAN : k;
        }, here);
        if (!then.contains(c) || reached.contains(home) && !then.contains(home)) return false;
        for (Cell d : drops) if (reached.contains(d) && !then.contains(d)) return false;
        return true;
    }

    private Op dig(View w, List<Place> places, Map<Cell, Integer> dist, List<Fall> hot, Map<Cell, Double> targets, boolean wet, Cell[] of) {
        Op best = null;
        double bc = 1e9;
        for (Place p : places) {
            double walk = p.here() ? 0 : 1 + 0.15 * dist.getOrDefault(p.cell(), 0);
            if (walk >= bc || !stands(w, p) || hot(hot, p.cell()) || !p.here() && given(op(Do.WALK, p.cell(), null))) continue;
            for (var e : targets.entrySet()) {
                Cell c = e.getKey();
                if (walk + e.getValue() >= bc || p.cell().y() <= c.y() || p.under(c) || hot(hot, c)) continue;
                double[] a = seeBlock(w, p, c);
                if (a == null) continue;
                Op d = new Op(Do.BREAK, c, null, a[0], a[1], a[2], 0, wet ? "beside the pit" : "dry");
                if (given(d)) continue;
                bc = walk + e.getValue();
                best = p.here() ? d : op(Do.WALK, p.cell(), "to dig " + c);
                of[0] = c;
            }
        }
        return best;
    }

    /** A pit the water would fill if put into {@code c}, or null if it would run out of it: the obsidian (or lava to be) round it.
     *  {@code cells} gets the pit's own. */
    private Set<Cell> pit(World w, Cell c, Set<Cell> cells) {
        Set<Cell> in = new LinkedHashSet<>(Set.of(c)), rim = new LinkedHashSet<>();
        ArrayDeque<Cell> q = new ArrayDeque<>(in);
        while (!q.isEmpty()) {
            Cell o = q.poll();
            if (in.size() > 60 || !holds(w, o) && !contained(w, o)) return null;
            for (int i = 1; i <= 4; i++) {
                Cell n = side(o, i);
                Kind k = at(w, n);
                if (k.walk() && in.add(n)) q.add(n);
                if ((k == Kind.OBSIDIAN || k == Kind.LAVA) && pool.contains(n) && at(w, up(n)).walk()) rim.add(n);
            }
        }
        cells.addAll(in);
        return rim;
    }

    /** Its open sides are holes of the same layer. */
    private static boolean contained(World w, Cell c) {
        for (int i = 0; i < 5; i++) { Kind k = at(w, side(c, i)); if (!k.full() && !k.lava() && k != Kind.WATER && (i == 0 || !k.walk())) return false; }
        return true;
    }

    /** Water into the layer: into a hole that is there, or a lava cell with a wall to click on, else a hole is dug for it. */
    private Op openPit(View w, Set<Cell> reached, List<Cell> drops, List<Place> places, Map<Cell, Integer> dist, List<Fall> hot, Set<Cell> near) {
        Op best = null;
        double bc = 1e9;
        Map<Cell, Double> cost = new LinkedHashMap<>();
        for (Cell c : pool) {
            Kind k = at(w, c);
            if (!at(w, up(c)).walk() || k != Kind.OBSIDIAN && k != Kind.LAVA && k != Kind.FLOW && k != Kind.AIR || hot(hot, c)) continue;
            Set<Cell> in = new HashSet<>(), rim = pit(k == Kind.OBSIDIAN ? open(w, c) : w, c, in);
            if (rim == null) continue;
            rim.retainAll(near);
            boolean way = false;
            for (Cell q : in) way |= access(dist.keySet(), q);
            if (rim.isEmpty() && k != Kind.OBSIDIAN || !way || pits.getOrDefault(c, -1) == digs) continue;   // (poured there before, and nothing came of it)
            // (over lava a dug hole loses its drop, mostly)
            cost.put(c, (k == Kind.OBSIDIAN ? 6.0 + (at(w, down(c)).lava() ? 4 : 0) : k == Kind.LAVA ? 2.0 : 0.0) - 0.3 * Math.min(10, rim.size()) + 0.7 * openLava(w, c));
        }
        Map<Cell, Boolean> keeps = new HashMap<>();
        for (Place p : places) {
            double walk = p.here() ? 0 : 1 + 0.15 * dist.getOrDefault(p.cell(), 0);
            if (!stands(w, p) || hot(hot, p.cell()) || !p.here() && given(op(Do.WALK, p.cell(), null))) continue;
            for (var e : cost.entrySet()) {
                Cell c = e.getKey();
                if (walk + e.getValue() >= bc || p.cell().y() <= c.y() || p.under(c)) continue;
                boolean dug = at(w, c) == Kind.OBSIDIAN;
                World v = dug ? open(w, c) : w;
                if (lavaAt(w, c) && Math.max(Math.abs(p.cell().x() - c.x()), Math.abs(p.cell().z() - c.z())) < 2) continue;
                Op d = pour(v, p, c, "into the pit");
                if (d != null && dug) {
                    double[] a = seeBlock(w, p, c);
                    d = a == null ? null : new Op(Do.BREAK, c, null, a[0], a[1], a[2], 0, "a hole for the water");
                }
                if (d == null || given(d) || dug && !keeps.computeIfAbsent(c, q -> keepsWays(w, places.get(0), reached, q, drops))) continue;
                bc = walk + e.getValue();
                best = p.here() ? d : op(Do.WALK, p.cell(), "to open a pit at " + c);
            }
        }
        if (best != null && best.what == Do.BREAK) digging = best.cell;
        if (best != null && best.what == Do.POUR) pits.put(best.cell, digs);
        return best;
    }

    private static World open(World w, Cell c) { return (x, y, z) -> x == c.x() && y == c.y() && z == c.z() ? Kind.AIR : w.at(x, y, z); }

    /** Water into a cell from a place it can be scooped up from again, or null. */
    private Op pour(World w, Place p, Cell c, String why) {
        if (p.inBody(c) || seeSource(w, p, c) == null) return null;
        for (int i = 0; i < 5; i++) {
            double[] a = at(w, side(c, i)).full() ? seeFace(w, p, c, side(c, i)) : null;
            Op o = a == null ? null : new Op(Do.POUR, c, side(c, i), a[0], a[1], a[2], 0, why);
            if (o != null && !given(o)) return o;
        }
        return null;
    }

    /** To the nearest drop. Those it stood by without getting are left. */
    private Op collect(View w, Place here, List<Place> places, List<Cell> drops) {
        if (src != null) { Op s = scoop(w, here); if (s != null) return s; }
        for (int near = 0; near <= 1; near++) for (Place p : places) for (Cell d : drops) {
            int dy = d.y() - p.cell().y(), dx = Math.abs(d.x() - p.cell().x()), dz = Math.abs(d.z() - p.cell().z());
            if (dy < 0 || dy > 1 || Math.max(dx, dz) > near || !safe(w, p.cell())) continue;
            Op walk = op(Do.WALK, p.cell(), "for the drop at " + d);
            if (p.here()) { failed.merge("take " + d, 1, Integer::sum); return waits(10, "for the drop at " + d); }
            if (!given(walk)) return walk;
        }
        for (Cell d : drops) failed.merge("take " + d, 2, Integer::sum);
        return null;
    }

    /** The top of the pool lies two to four below the bank: steps put down on it (it is obsidian by now), or the drops could not be got. */
    private Op steps(World w, List<Place> places, Map<Cell, Integer> dist, List<Fall> hot) {
        boolean any = false;
        for (Cell c : pool) any |= at(w, c) == Kind.OBSIDIAN && at(w, up(c)).walk() && !dist.containsKey(up(c)) && safe(w, up(c));
        if (!any) return null;
        List<Cell> best = null;
        double bc = 1e9;
        for (Place q : places) for (int i = 1; i <= 4 && safe(w, q.cell()); i++) {
            List<Cell> put = new ArrayList<>();
            Cell c = q.cell();
            boolean good = false;
            for (int j = 1; j <= 4; j++) {
                c = down(side(c, i));   // the feet on step j
                Cell g = down(c);
                if (!at(w, c).walk() || !at(w, up(c)).walk() || !at(w, up(up(c))).walk() || hot(hot, c)) break;
                if (at(w, g).full()) { good = j > 1 && !dist.containsKey(c) && safe(w, c); break; }
                List<Cell> col = new ArrayList<>();
                while (at(w, g).walk() && col.size() < 5) { col.add(0, g); g = down(g); }
                if (!at(w, g).full()) break;
                put.addAll(col);
            }
            double k = put.size() + 0.1 * dist.getOrDefault(q.cell(), 0);
            if (good && k < bc && put.size() <= 6) { bc = k; best = put; }
        }
        if (best == null) return null;
        for (Cell b : best) for (Place p : places) {
            if (p.inBody(b) || !safe(w, p.cell()) || dist.containsKey(b) && p.cell().y() <= b.y()) continue;
            for (int i = 0; i < 5; i++) {
                double[] a = at(w, side(b, i)).full() ? seeFace(w, p, b, side(b, i)) : null;
                if (a == null) continue;
                Op o = new Op(Do.PLACE, b, side(b, i), a[0], a[1], a[2], 0, "a step down to the pool"), walk = op(Do.WALK, p.cell(), "to put a step");
                if (!given(p.here() ? o : walk)) return p.here() ? o : walk;
            }
        }
        return null;
    }

    /** Lava falls over the pool: their sources filled in, if CellBuilder finds a way without climbing. */
    private Op plug(View w, Place here, List<Fall> hot) {
        if (hot.isEmpty()) return null;
        int y = hot.get(0).cell.y();
        Set<Cell> seen = new HashSet<>(), from = new LinkedHashSet<>();
        for (Fall f : hot) seen.add(f.cell);
        ArrayDeque<Cell> q = new ArrayDeque<>(seen);
        while (!q.isEmpty() && seen.size() < 1500) {
            Cell c = q.poll();
            for (int i = 1; i < 6; i++) {
                Cell n = side(c, i);
                if (!at(w, n).lava() || pool.contains(n) || !seen.add(n)) continue;
                if (at(w, n) == Kind.LAVA) from.add(n); else q.add(n);
            }
        }
        if (from.isEmpty()) return hot.isEmpty() || drain > 0 ? null : settleFalls();
        if (springs == null) springs = new CellBuilder(List.of(new Stage("springs", Map.of())), from, Set.of(), null, y - 1);
        for (int i = 0; i < 12; i++) {
            CellBuilder.Op o = springs.next(w, here.x(), here.y(), here.z());
            if (o.blind() || o.cell() == null) return null;
            Op r = switch (o.what()) {
                // (it only looks at the cells next to a place, not at falls nearby or at lava one could drop into)
                case WALK -> safe(w, o.cell()) && !near(hot, o.cell(), 3) && hop(w, here.cell(), o.cell()) != null ? op(Do.WALK, o.cell(), "to a lava spring") : null;
                case BREAK -> new Op(Do.BREAK, o.cell(), null, o.cell().x() + 0.5, o.cell().y() + 0.5, o.cell().z() + 0.5, 0, "in the way to a lava spring");
                case PLACE -> new Op(Do.PLACE, o.cell(), o.against(), (o.cell().x() + o.against().x() + 1) / 2.0, (o.cell().y() + o.against().y() + 1) / 2.0, (o.cell().z() + o.against().z() + 1) / 2.0, 0, "a lava spring closed");
                default -> null;
            };
            if (r != null && !given(r)) return r;
            if (o.what() == CellBuilder.Do.WAIT) return null;
            for (int j = 0; j < 3; j++) springs.failed(o);
        }
        return null;
    }

    private int fallWaits;

    /** The falls have no source left: they run off (30 ticks a cell). */
    private Op settleFalls() { return fallWaits++ < 40 ? waits(20, "a lava fall running off") : null; }

    // --------------------------------------------------------------------------------------------------- places and sight

    /**
     * Where one can stand: on a full block, no lava or fire at the body or beside it, none to step or fall into beside it, none over the head.
     * Lava under a full block does not count: nobody gets at it, and the floors of a pit are such.
     */
    static boolean safe(World w, Cell c) {
        if (!at(w, down(c)).full() || !at(w, c).walk() || !at(w, up(c)).walk()) return false;
        return dryRound(w, c);
    }

    private static boolean dryRound(World w, Cell c) {
        if (!at(w, down(c)).full() || at(w, c.add(0, 2, 0)).lava()) return false;
        for (int i = 1; i <= 4; i++) {
            Cell n = side(c, i);
            Kind a = at(w, n), b = at(w, up(n));
            if (a.lava() || b.lava() || a == Kind.FIRE || b == Kind.FIRE) return false;
            for (int h = 0; h < 5 && !at(w, n).full(); h++) { if (at(w, n).lava()) return false; n = down(n); }
        }
        return true;
    }

    /** Fit for a long dig: safe (all of {@link #places} but the first is), the player well on its block. */
    private static boolean stands(World w, Place p) {
        return !p.here() || safe(w, p.cell()) && Math.abs(p.x() - p.cell().x() - 0.5) <= 0.45 && Math.abs(p.z() - p.cell().z() - 0.5) <= 0.45;
    }

    private static Place mid(Cell c) { return new Place(c, c.x() + 0.5, c.y(), c.z() + 0.5, false); }

    /** Where the player is, then every safe place it can walk to in steps of one up or down, nearest first; {@code wade}: through water too. */
    private static List<Place> places(World w, Place here, boolean wade, Map<Cell, Integer> dist) {
        List<Place> out = new ArrayList<>(List.of(here));
        ArrayDeque<Cell> q = new ArrayDeque<>(List.of(here.cell()));
        dist.put(here.cell(), 0);
        while (!q.isEmpty() && out.size() < 900) {
            Cell c = q.poll();
            for (int i = 1; i <= 4; i++) for (int dy : new int[] {0, 1, -1}) {
                Cell n = side(c, i).add(0, dy, 0);
                if (dist.containsKey(n) || Math.abs(n.x() - here.cell().x()) > FAR || Math.abs(n.z() - here.cell().z()) > FAR) continue;
                if (!(wade && at(w, n) == Kind.WATER && at(w, up(n)).walk() ? dryRound(w, n) : safe(w, n))) continue;
                if (dy == 1 && !at(w, c.add(0, 2, 0)).walk() || dy == -1 && !at(w, n.add(0, 2, 0)).walk()) continue;
                dist.put(n, dist.get(c) + 1);
                q.add(n);
                out.add(mid(n));
            }
        }
        return out;
    }

    /** The walker goes the shortest way, along open lava if that is it. So it gets a goal only as far off as no short way to it has an
     *  unsafe cell: on the way of safe cells the last one with none in the box between. Null: no safe way known. */
    private static Cell hop(World w, Cell here, Cell to) {
        Map<Cell, Integer> d = new HashMap<>();
        places(w, mid(here), true, d);
        if (!d.containsKey(to)) return null;
        for (Cell c = to; !c.equals(here); ) {
            if (d.get(c) == 1 || clear(w, here, c)) return c;
            Cell back = null;
            for (int i = 1; i <= 4 && back == null; i++) for (int dy = -1; dy <= 1; dy++) {
                Cell n = side(c, i).add(0, dy, 0);
                if (d.getOrDefault(n, -1) == d.get(c) - 1 && (dy != 1 || at(w, up(up(c))).walk()) && (dy != -1 || at(w, up(up(n))).walk())) { back = n; break; }
            }
            if (back == null) return c;
            c = back;
        }
        return to;
    }

    private static boolean clear(World w, Cell a, Cell b) {
        for (int x = Math.min(a.x(), b.x()); x <= Math.max(a.x(), b.x()); x++) for (int z = Math.min(a.z(), b.z()); z <= Math.max(a.z(), b.z()); z++)
            for (int y = Math.min(a.y(), b.y()) - 1; y <= Math.max(a.y(), b.y()) + 1; y++) {
                Cell c = new Cell(x, y, z);
                Kind k = at(w, c), u = at(w, up(c));
                if (!c.equals(a) && at(w, down(c)).full() && (k.walk() || k == Kind.WATER) && (u.walk() || u == Kind.WATER) && !dryRound(w, c)) return false;
            }
        return true;
    }

    private static final double[] OFF = {0, 0.3, -0.3};

    private static boolean far(Place p, Cell c) {
        double x = c.x() + 0.5 - p.x(), y = c.y() - 0.62 - 0.5 - p.y(), z = c.z() + 0.5 - p.z();
        return x * x + y * y + z * z > 27;
    }

    /** A point on the face of {@code n} towards the open cell {@code c} that a look from the place hits first, or null. */
    private static double[] seeFace(World w, Place p, Cell c, Cell n) {
        if (far(p, c)) return null;
        double ex = p.x(), ey = p.y() + EYE, ez = p.z();
        int dx = n.x() - c.x(), dy = n.y() - c.y(), dz = n.z() - c.z();
        for (double u : OFF) for (double v : OFF) {
            double x = c.x() + 0.5 + dx * 0.5 + (dx == 0 ? u : 0), y = c.y() + 0.5 + dy * 0.5 + (dy == 0 ? dx == 0 ? v : u : 0), z = c.z() + 0.5 + dz * 0.5 + (dz == 0 ? v : 0);
            if (CellBuilder.dist(ex, ey, ez, x, y, z) > REACH || (ex - x) * -dx + (ey - y) * -dy + (ez - z) * -dz < 0.1) continue;
            if (CellBuilder.blocker(w, ex, ey, ez, x - dx * 0.02, y - dy * 0.02, z - dz * 0.02, null) == null && hits(w, ex, ey, ez, x, y, z, n)) return new double[] {x, y, z};
        }
        return null;
    }

    /** A look at the point ends on the block, and so do those a little beside it: the ray goes past other blocks' edges, and a look is not exact. */
    private static boolean hits(World w, double ex, double ey, double ez, double x, double y, double z, Cell n) {
        for (int i = 0; i < 7; i++) {
            double[] d = {0, 0, 0};
            if (i > 0) d[(i - 1) / 2] = i % 2 == 0 ? 0.03 : -0.03;
            double tx = x + d[0], ty = y + d[1], tz = z + d[2];   // (and on into the block)
            if (CellBuilder.blocker(w, ex, ey, ez, tx + (tx - ex) * 0.02, ty + (ty - ey) * 0.02, tz + (tz - ez) * 0.02, n) != null) return false;
        }
        return true;
    }

    /** A point of a block in sight: its top first. */
    private static double[] seeBlock(World w, Place p, Cell c) {
        if (far(p, c)) return null;
        double ex = p.x(), ey = p.y() + EYE, ez = p.z();
        for (double h : new double[] {0.98, 0.5}) for (double u : OFF) for (double v : OFF) {
            double x = c.x() + 0.5 + u, y = c.y() + h, z = c.z() + 0.5 + v;
            if (CellBuilder.dist(ex, ey, ez, x, y, z) <= REACH && CellBuilder.blocker(w, ex, ey, ez, x, y, z, c) == null) return new double[] {x, y, z};
        }
        return null;
    }

    /** A point in a water source (or where one is to be) that an empty bucket gets at: no lava source on the way, it would take that. */
    private static double[] seeSource(World w, Place p, Cell c) {
        if (far(p, c)) return null;
        World v = (x, y, z) -> { Kind k = w.at(x, y, z); return k == Kind.LAVA ? Kind.WEAK : k; };
        double ex = p.x(), ey = p.y() + EYE, ez = p.z();
        for (double h : new double[] {0.5, 0.8}) for (double u : OFF) for (double t : OFF) {
            double x = c.x() + 0.5 + u, y = c.y() + h, z = c.z() + 0.5 + t;
            if (CellBuilder.dist(ex, ey, ez, x, y, z) <= REACH && CellBuilder.blocker(v, ex, ey, ez, x, y, z, c) == null) return new double[] {x, y, z};
        }
        return null;
    }
}
