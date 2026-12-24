package mcb.gather;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import mcb.gather.BlazeFight.Ball;
import mcb.gather.BlazeFight.Blaze;
import mcb.gather.BlazeFight.Me;
import mcb.gather.BlazeFight.Room;

/**
 * Builds the room of {@link BlazeFight} at a live blaze spawner, under fire, and fights in it; no game code, the client carries it out.
 *
 * <p>The place is always the same (26.2: NetherFortressPieces.MonsterThrone): a platform of nether brick 5 x 5 with the spawner in its middle, a kerb
 * and a fence round three sides, and on the fourth three steps of full blocks down between two walls to the bridge. In the room's frame (see
 * BlazeFight; heights over the platform's floor): platform a,c -2..2, fences at a 3 and c -3, 3, steps at a -3 (feet at -1), -4 (-2) and -5 (-3),
 * walls at c -2, 2 beside them, bridge at feet height -3 from a -6 on. A fence stops blazes, sight and balls as a wall does, up to 1.5.
 *
 * <p>So only the cell has to be built under fire, over the steps: {@link #CELL}. From behind its slabs nothing sees the bot, roof or no roof,
 * and blazes that see nobody sink to the platform and come to the gap. The roof ({@link #ROOF}) keeps them in reach; it is put up when nothing is alive
 * on the platform.
 */
public final class BlazeRoom {
    /** What a block of the world is, as far as it matters here. SLAB: an upper half slab. OTHER: anything else in the way (a fence, the spawner). */
    public enum Is { AIR, FULL, SLAB, FIRE, OTHER, UNKNOWN }
    public interface World { Is at(int x, int y, int z); }

    public enum Do {
        /** Nothing, shield down. */
        WAIT,
        /** Shield up, facing look. */
        SHIELD,
        /** Hit the blaze target at look. */
        HIT,
        /** Walk straight to go, jump if told. */
        GO,
        /** Put a block (a slab: into the upper half) into cell, on the side of against. */
        PLACE,
        /** Hit out the fire in cell. */
        DOUSE,
        /** What {@link Act#fight} says. */
        FIGHT
    }

    /** {@code cell}, {@code against}: blocks of the world, or null. */
    public record Act(Do what, boolean sneak, boolean jump, int target, double lookX, double lookY, double lookZ, double goX, double goZ,
                      int[] cell, int[] against, boolean slab, BlazeFight.Act fight) { }

    /** For the comparisons: {@code shield}: against what comes; {@code hit}: what is in reach while building; {@code roof}: 0 none, 1 once the
     *  platform is empty, 2 at once whatever comes, 3 at once but only in good health (back into the cell when it drops), 4 with
     *  few blazes there and in good health; {@code low}: the cell's floor from below, in the lee of the steps; {@code raise}: ticks the shield is up before a ball. */
    public record Tactics(boolean shield, boolean hit, int roof, boolean low, int raise) { }
    public static final Tactics BEST = new Tactics(true, true, 4, false, 14);

    /** A cell and the neighbour (da dy dc) it is put against, and where the bot stands for it (a; c 0). */
    record Job(int a, int y, int c, int da, int dy, int dc, boolean slab, double stand) { }

    static final double HOME = -3.95;
    /** The cell's floor, from the step under the platform, or from the foot of the steps. */
    private static List<Job> floor(double stand) {
        return List.of(new Job(-4, -1, 1, 0, 0, 1, false, stand), new Job(-4, -1, -1, 0, 0, -1, false, stand), new Job(-4, -1, 0, 0, 0, 1, false, stand));
    }
    /** Up to the cell from the bridge once its floor covers the steps. */
    static final List<Job> RAMP = List.of(new Job(-6, -3, 0, 0, -1, 0, false, -7.2), new Job(-5, -3, 0, 0, -1, 0, false, -7.2), new Job(-5, -2, 0, 0, -1, 0, false, -7.2));
    /** The rest of the cell, from inside: the gap first, then the sides, the lid (one block outside the wall holds it), the back. */
    static final List<Job> CELL = cell();
    static final List<Job> ROOF = roof();

    private static List<Job> cell() {
        List<Job> l = new ArrayList<>();
        for (int s : new int[] {1, -1}) l.add(new Job(-3, 1, 2 * s, 0, -1, 0, false, HOME));
        for (int s : new int[] {1, -1}) l.add(new Job(-3, 1, s, 0, 0, s, true, HOME));
        l.add(new Job(-3, 1, 0, 0, 0, 1, true, HOME));
        for (int s : new int[] {1, -1}) l.add(new Job(-3, -1, s, 0, 0, s, false, HOME));
        l.add(new Job(-3, -1, 0, 0, 0, 1, false, HOME));
        for (int y = 0; y <= 1; y++) for (int s : new int[] {1, -1}) l.add(new Job(-4, y, 2 * s, 0, -1, 0, false, HOME));
        l.add(new Job(-4, 2, 2, 0, -1, 0, false, HOME));
        for (int c = 1; c >= -1; c--) l.add(new Job(-4, 2, c, 0, 0, 1, false, HOME));
        for (int s : new int[] {1, -1}) l.add(new Job(-5, -1, s, 0, 0, s, false, HOME));
        l.add(new Job(-5, -1, 0, 0, 0, 1, false, HOME));
        for (int y = 0; y <= 1; y++) for (int c : new int[] {0, 1, -1}) l.add(new Job(-5, y, c, 0, -1, 0, false, HOME));
        return l;
    }

    /** From the far fence to the bot, so that it sees the face for each. */
    private static List<Job> roof() {
        List<Job> l = new ArrayList<>();
        for (int a = 2; a >= -2; a--) for (int c : new int[] {0, 1, -1, 2, -2}) l.add(new Job(a, 2, c, 1, 0, 0, false, a == -2 ? -2 : -0.85));
        return l;
    }

    private final Room room;
    private final Tactics how;
    private final BlazeFight fight;
    private final Map<Integer, Integer> litSince = new HashMap<>();
    /** Cells put, and until when to believe it without seeing it. */
    private final Map<Job, Integer> put = new HashMap<>();
    private final Map<Job, Integer> tries = new HashMap<>();
    private World w;
    private Me me;
    private int t, placeAt, closedAt = -1, roofedAt = -1;
    private boolean roofing;
    private double a, c, h;
    /** The feet's height when last on the ground. */
    private int ground = -3;

    public BlazeRoom(Room room) { this(room, BEST); }
    public BlazeRoom(Room room, Tactics how) { this.room = room; this.how = how; fight = new BlazeFight(room); }

    /** The tick the cell was closed and the roof was whole, or -1. */
    public int closedAt() { return closedAt; }
    public int roofedAt() { return roofedAt; }

    /**
     * The room's frame if the spawner at x y z stands on the platform of a fortress as the game makes it, seen from its steps, else null. What this looks
     * at stays when the room is built.
     */
    public static Room find(World w, int x, int y, int z) {
        for (int[] d : new int[][] {{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
            Room r = new Room(x + 0.5, y, z + 0.5, d[0], d[1]);
            boolean ok = is(w, r, -4, -3, 0) == Is.FULL && is(w, r, -3, -2, 0) == Is.FULL && is(w, r, -5, -4, 0) == Is.FULL && is(w, r, 3, 2, 0) == Is.OTHER;
            for (int i = -2; i <= 2 && ok; i++) {
                ok = is(w, r, 3, 0, i) == Is.FULL && is(w, r, i, 0, 3) == Is.FULL && is(w, r, i, 0, -3) == Is.FULL && is(w, r, 3, 1, i) == Is.OTHER
                    && is(w, r, i, 1, 3) == Is.OTHER && is(w, r, i, 1, -3) == Is.OTHER;
                for (int j = -2; j <= 2 && ok; j++) ok = is(w, r, i, -1, j) == Is.FULL;
            }
            for (int i = -5; i <= -3 && ok; i++) for (int s = -2; s <= 2; s += 4) ok &= is(w, r, i, -1, s) == Is.FULL;
            if (ok && is(w, r, -3, 0, 2) == Is.FULL && is(w, r, -3, 0, -2) == Is.FULL) return r;
        }
        return null;
    }

    private static Is is(World w, Room r, int a, int y, int c) { int[] b = r.block(a, y, c); return w.at(b[0], b[1], b[2]); }

    /** Blocks and slabs still missing for all of it. */
    public static int[] missing(World w, Room r) {
        int[] n = new int[2];
        for (List<Job> l : List.of(floor(0), CELL, ROOF)) for (Job j : l) if (is(w, r, j.a, j.y, j.c) != (j.slab ? Is.SLAB : Is.FULL)) n[j.slab ? 1 : 0]++;
        return n;
    }

    /** Whether a bot with its feet there can begin: in the closed cell, or on the bridge or the steps with a free straight way up. */
    public static boolean canStart(World w, Room r, double x, double y, double z) {
        double a = r.in(x, z), h = y - r.y();
        if (Math.abs(r.side(x, z)) > 1.45 || a > -2.6 || a < -24) return false;
        if (a > -4.6 && Math.abs(h) < 0.1) return true;
        BlazeRoom b = new BlazeRoom(r);
        b.w = w;
        int f = (int) Math.rint(h);
        if (is(w, r, -4, -1, 0) == Is.FULL) return false;   // (the way up is built over)
        for (int i = (int) Math.rint(a); i <= -3; i++) {
            int n = b.feet(i, f);
            if (n < f - 1 || !solid(is(w, r, i, n - 1, 0)) || solid(is(w, r, i, n, 0)) || solid(is(w, r, i, n + 1, 0))) return false;
            f = n;
        }
        return f == -1;
    }

    public Act tick(Me me, List<Blaze> blazes, List<Ball> balls, List<double[]> rods, List<double[]> fires, World w) {
        t++;
        this.w = w;
        this.me = me;
        a = room.in(me.x(), me.z()); c = room.side(me.x(), me.z()); h = me.y() - room.y();
        if (Math.abs(h - Math.rint(h)) < 0.02 && solid(is(cellA(), (int) Math.rint(h) - 1, 0))) ground = (int) Math.rint(h);
        java.util.Set<Integer> here = new java.util.HashSet<>();
        int pen = 0;   // (how many blazes are on the platform or in the way up to it)
        for (Blaze b : blazes) {
            here.add(b.id());
            if (b.lit()) litSince.putIfAbsent(b.id(), t); else litSince.remove(b.id());
            double ba = room.in(b.x(), b.z()), bc = room.side(b.x(), b.z());
            if (ba > -4.6 && ba < 2.7 && Math.abs(bc) < 2.7 && b.y() - room.y() > -1.5 && b.y() - room.y() < 3.5) pen++;
        }
        litSince.keySet().retainAll(here);
        BlazeFight.Act f = fight.tick(me, blazes, balls, rods, fires);
        put.entrySet().removeIf(e -> e.getValue() <= t);

        List<Job> jobs = new ArrayList<>(floor(how.low ? -5 : -3));
        // (its floor in place and the bot still down on the bridge: another way up)
        if (done(jobs.get(2)) && h < -1.5) jobs.addAll(RAMP);
        jobs.addAll(CELL);
        if (closedAt < 0) {
            boolean all = true;
            for (Job j : jobs) all &= done(j);
            if (!all || a > -3.6 || a < -4.4) return build(jobs, blazes, balls);
            boolean seen = true;
            for (Job j : jobs) seen &= ok(j);
            if (seen) closedAt = t;
        }
        if (roofedAt < 0 && how.roof > 0) {
            boolean all = true, seen = true;
            for (Job j : ROOF) { all &= done(j); seen &= ok(j); }
            if (seen) { roofedAt = t; fight.roofed(); }
            if (all) roofing = false;
            else if (how.roof == 2) roofing = true;
            else if (how.roof == 4) roofing = roofing ? pen <= 2 && me.health() >= 13 : pen <= 1 && me.health() >= 18;   // (one that touches it takes 3 health twice a second, and it is slow behind its shield)
            else roofing = (how.roof == 3 || pen == 0 && rods.isEmpty()) && me.health() >= (roofing ? BlazeFight.CAREFUL : 16);
            if (roofing) return build(ROOF, blazes, balls);
        }
        return new Act(Do.FIGHT, f.sneak(), false, f.target(), f.lookX(), f.lookY(), f.lookZ(), f.goX(), f.goZ(), null, null, false, f);
    }

    // ------------------------------------------------------------------------------------------------------ building

    private Act build(List<Job> jobs, List<Blaze> blazes, List<Ball> balls) {
        if (how.shield) {
            double[] at = threat(blazes, balls);
            if (at != null) return act(Do.SHIELD, at);
        }
        int[] fire = fire();
        if (fire != null) return new Act(Do.DOUSE, false, false, -1, fire[0] + 0.5, fire[1] + 0.05, fire[2] + 0.5, me.x(), me.z(), fire, null, false, null);
        if (how.hit && me.ready()) for (Blaze b : blazes) {
            double[] p = aim(b);
            if (p != null) return new Act(Do.HIT, false, false, b.id(), p[0], p[1], p[2], me.x(), me.z(), null, null, false, null);
        }
        Job next = null;
        for (Job j : jobs) {
            if (done(j)) continue;
            if (next == null) next = j;
            Is k = is(j.a, j.y, j.c), on = is(j.a + j.da, j.y + j.dy, j.c + j.dc);
            if (k != Is.AIR && k != Is.FIRE || taken(j, blazes) || !solid(on) && !put.containsKey(at(jobs, j.a + j.da, j.y + j.dy, j.c + j.dc))) continue;
            next = j;
            break;
        }
        if (next == null) return go(HOME);   // (all put, not yet seen, or the bot not yet in the cell)
        if (Math.abs(a - next.stand) > 0.25 || Math.abs(c) > 0.3 || h != Math.rint(h) && Math.abs(h - Math.rint(h)) > 0.02 || Math.rint(h) != feet((int) Math.rint(next.stand), ground)) return go(next.stand);
        if (t < placeAt || put.containsKey(next)) return act(Do.WAIT, room.world(next.a, room.y() + next.y + 0.5, next.c));
        placeAt = t + 4;
        put.put(next, t + 16);
        tries.merge(next, 1, Integer::sum);
        double[] on = room.world(next.a + next.da * 0.5, room.y() + next.y + 0.5 + next.dy * 0.5 + (next.slab ? 0.25 : 0), next.c + next.dc * 0.5);
        return new Act(Do.PLACE, false, false, -1, on[0], on[1], on[2], me.x(), me.z(), room.block(next.a, next.y, next.c),
            room.block(next.a + next.da, next.y + next.dy, next.c + next.dc), next.slab, null);
    }

    private static Job at(List<Job> jobs, int a, int y, int c) {
        for (Job j : jobs) if (j.a == a && j.y == y && j.c == c) return j;
        return null;
    }

    private boolean ok(Job j) { return is(j.a, j.y, j.c) == (j.slab ? Is.SLAB : Is.FULL); }
    private boolean done(Job j) { return ok(j) || put.containsKey(j); }

    /** A blaze is in the way there. (The bot itself is not asked for: it walks out of it to where it stands for the job.) */
    private boolean taken(Job j, List<Blaze> blazes) {
        for (Blaze b : blazes) if (in(j, room.in(b.x(), b.z()), b.y() - room.y(), room.side(b.x(), b.z()))) return true;
        return false;
    }
    private static boolean in(Job j, double a, double y, double c) {
        return Math.abs(a - j.a) < 0.8 && Math.abs(c - j.c) < 0.8 && y < j.y + 1 && y + 1.8 > j.y;
    }

    // ------------------------------------------------------------------------------------------------------ walking

    private int cellA() { return (int) Math.rint(a); }

    /** The height to stand at in a, coming from height from: at most one up, else the highest one down; from itself if there is none. */
    private int feet(int a, int from) {
        for (int y = from + 1; y >= from - 4; y--) if (solid(is(a, y - 1, 0)) && !solid(is(a, y, 0)) && !full(is(a, y + 1, 0))) return y;
        return from;
    }

    private Act go(double ga) {
        int from = cellA(), to = (int) Math.rint(ga), n = from == to ? to : from + Integer.signum(to - from);
        double na = from == to ? ga : n;
        boolean jump = feet(n, ground) > h + 0.4 && Math.abs(n - a) < 1.25;
        boolean sneak = is(-3, 1, 0) == Is.SLAB && is(-3, -1, 0) == Is.FULL && (BlazeFight.under(a) || n == -3 && a > -2.6 && a < -2);
        double[] g = room.world(na, 0, 0), look = room.world(na + (na > a ? 2 : -2), me.y() + 1.62, 0);
        return new Act(Do.GO, sneak, jump, -1, look[0], look[1], look[2], g[0], g[2], null, null, false, null);
    }

    // ------------------------------------------------------------------------------------------------------ danger

    /** Where to hold the shield now, or null: a ball that comes, a lit blaze that sees the bot, one beside it. */
    private double[] threat(List<Blaze> blazes, List<Ball> balls) {
        List<double[]> all = new ArrayList<>();
        double[] first = null;
        double soonest = how.raise;
        for (Ball b : balls) {
            double in = BlazeFight.arrives(me, b);
            if (in >= how.raise) continue;
            double[] p = {b.x(), b.y(), b.z()};
            all.add(p);
            if (in < soonest) { soonest = in; first = p; }
        }
        for (Blaze b : blazes) {
            double d = Math.sqrt(sq(b.x() - me.x()) + sq(b.y() - me.y()) + sq(b.z() - me.z()));
            double in = b.lit() ? BlazeFight.CHARGE - (t - litSince.get(b.id())) + Math.sqrt(d * 20) : d < 2.3 && !me.ready() ? 5 : 99;
            if (in >= how.raise || !sees(b)) continue;
            double[] p = {b.x(), b.y() + 1.2, b.z()};
            all.add(p);
            if (in < soonest) { soonest = in; first = p; }
        }
        if (first == null) return null;
        // the middle of all of them, if that still covers the first
        double sx = 0, sz = 0;
        for (double[] p : all) { double n = Math.max(0.1, Math.hypot(p[0] - me.x(), p[2] - me.z())); sx += (p[0] - me.x()) / n; sz += (p[2] - me.z()) / n; }
        double fx = first[0] - me.x(), fz = first[2] - me.z(), s = Math.hypot(sx, sz), n = Math.max(0.1, Math.hypot(fx, fz));
        if (s < 0.3 || (sx * fx + sz * fz) / s / n < 0.3) return first;
        return new double[] {me.x() + sx / s * 4, first[1], me.z() + sz / s * 4};
    }

    /** Whether the straight line from its eyes to the bot's is free. */
    private boolean sees(Blaze b) { return free(w, b.x(), b.y() + 1.53, b.z(), me.x(), me.y() + 1.62, me.z()); }

    /** Exact: every piece of the line between two faces of cells (or the middle height of one, for slabs) is asked for, however short. */
    static boolean free(World w, double x, double y, double z, double tx, double ty, double tz) {
        double[] cut = new double[8 + 2 * ((int) (Math.abs(tx - x) + 2 * Math.abs(ty - y) + Math.abs(tz - z)) + 3)];
        int n = 0;
        cut[n++] = 0;
        cut[n++] = 1;
        for (int i = (int) Math.ceil(Math.min(x, tx)); i <= Math.max(x, tx) && x != tx; i++) cut[n++] = (i - x) / (tx - x);
        for (int i = (int) Math.ceil(2 * Math.min(y, ty)); i <= 2 * Math.max(y, ty) && y != ty; i++) cut[n++] = (i / 2.0 - y) / (ty - y);
        for (int i = (int) Math.ceil(Math.min(z, tz)); i <= Math.max(z, tz) && z != tz; i++) cut[n++] = (i - z) / (tz - z);
        java.util.Arrays.sort(cut, 0, n);
        for (int i = 1; i < n; i++) {
            if (cut[i] - cut[i - 1] < 1e-9) continue;
            double k = (cut[i] + cut[i - 1]) / 2, py = y + (ty - y) * k;
            int by = (int) Math.floor(py);
            Is s = w.at((int) Math.floor(x + (tx - x) * k), by, (int) Math.floor(z + (tz - z) * k));
            if (s == Is.FULL || s == Is.OTHER || s == Is.SLAB && py - by >= 0.5) return false;
        }
        return true;
    }

    /** A point of the blaze that the sword reaches, or null. */
    private double[] aim(Blaze b) {
        double ex = me.x(), ey = me.y() + 1.62, ez = me.z();
        double[] best = null;
        double bd = BlazeFight.REACH;
        for (double u = 0.2; u < 1.75; u += 0.3) {
            double[] p = {Math.max(b.x() - 0.2, Math.min(b.x() + 0.2, ex)), b.y() + u, Math.max(b.z() - 0.2, Math.min(b.z() + 0.2, ez))};
            double d = Math.sqrt(sq(p[0] - ex) + sq(p[1] - ey) + sq(p[2] - ez));
            if (d < bd && free(w, p[0], p[1], p[2], ex, ey, ez)) { bd = d; best = p; }
        }
        return best;
    }

    /** Fire where the bot stands or goes next. */
    private int[] fire() {
        for (int da = 0; da <= 1; da++) for (int s = -1; s <= 1; s += 2) for (int dc = -1; dc <= 1; dc++) for (int y = ground + 1; y >= ground - 1; y--) {
            int ca = cellA() + s * da;
            if (is(ca, y, dc) == Is.FIRE) return room.block(ca, y, dc);
        }
        return null;
    }

    // ------------------------------------------------------------------------------------------------------ small things

    private Is is(int a, int y, int c) { return is(w, room, a, y, c); }
    private static boolean solid(Is s) { return s == Is.FULL || s == Is.SLAB || s == Is.OTHER; }
    private static boolean full(Is s) { return s == Is.FULL || s == Is.OTHER; }
    private static double sq(double d) { return d * d; }
    private Act act(Do what, double[] look) { return new Act(what, false, false, -1, look[0], look[1], look[2], me.x(), me.z(), null, null, false, null); }
}
