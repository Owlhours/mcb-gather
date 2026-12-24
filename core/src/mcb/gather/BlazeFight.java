package mcb.gather;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What to do each tick against the blazes of a spawner with a sword and a shield, from a cell beside a closed room; no game code, the client
 * ({@code BlazeRun}) carries it out.
 *
 * <p>The trick is the gap between cell and room, 3 wide and 1.5 high (under upper-half slabs). A blaze shoots and hits by hand only when the
 * straight line from its eyes to the player's eyes is free (26.2: BlazeAttackGoal). Its eyes are never under 1.53, those of a standing player at
 * 1.62: that line always ends at the slabs, while the sword goes down under them at the legs. The blaze (1.8 high) can't come through, the
 * player can, sneaking (1.5 high).
 *
 * <p>So the bot stands and hits whatever is in reach. Sneaking shows it to the blazes, and a blaze that has just lost sight of the player walks
 * to him for 4 ticks: short sneaks, with the shield up, pull them to the gap. When the room is empty it goes in for the rods.
 *
 * <p>Inside here places are in the room's own frame: a goes from the cell into the room, c sideways, 0 0 is the middle of the spawner. Whole
 * numbers are the middles of the blocks: room -2..2, the gap a = -3 and the cell a = -4, both c = -1..1.
 */
public final class BlazeFight {
    /** Ticks from lighting up to the first ball. */
    static final int CHARGE = 60;
    /** The shield is up this many ticks before a ball: 5 until it blocks, 5 for the way to the server and back. */
    static final int RAISE = 10;
    /** A hit reaches 3 blocks, from the eyes to the nearest point of the blaze. */
    static final double REACH = 2.9;
    /** Where the bot stands: this far in, and at most this far to the side. */
    static final double STAND = -3.9, SIDE = 1.15;
    /** Eyes over the feet, standing and sneaking. */
    static final double EYE = 1.62, LOW = 1.27;
    /** To be seen: this many ticks of sneaking, then this many of standing (a blaze walks in the first 4 of them). */
    static final int SHOW = 2, HIDE = 4;
    /** So far to the side of its place it need not walk. */
    static final double SLACK = 0.2;
    /** After so many ticks a lit blaze that has not gone dark is let shoot at the shield. */
    static final int PATIENCE = 80;
    /** Under this health it stays out of sight, and does not go in. */
    static final float CAREFUL = 10;

    /** The middle of the spawner, the room's floor, and the direction from the cell into the room (one of the two is 0, the other 1 or -1). */
    public record Room(double x, double y, double z, int inX, int inZ) {
        double in(double wx, double wz) { return (wx - x) * inX + (wz - z) * inZ; }
        double side(double wx, double wz) { return (wz - z) * inX - (wx - x) * inZ; }
        /** a, height, c (the height is the world's) to a place in the world. */
        double[] world(double a, double wy, double c) { return new double[] {x + a * inX - c * inZ, wy, z + a * inZ + c * inX}; }
        /** The world block of a cell a, y over the room's floor, c. */
        int[] block(int a, int up, int c) { double[] p = world(a, y, c); return new int[] {(int) Math.floor(p[0]), (int) Math.floor(y + 0.01) + up, (int) Math.floor(p[2])}; }
    }
    /** Feet positions. {@code lit}: about to shoot or shooting. */
    public record Blaze(int id, double x, double y, double z, boolean lit) { }
    /** A fireball in the air and how it moves per tick. */
    public record Ball(double x, double y, double z, double vx, double vy, double vz) { }
    /** The player's feet; {@code ready}: the sword has its full strength. */
    public record Me(double x, double y, double z, float health, boolean ready) { }

    public enum Do {
        /** Stand still, shield down. */
        WAIT,
        /** Stand still, shield up, facing look. */
        SHIELD,
        /** Hit what is at look, shield down. */
        HIT,
        /** Walk to go in a straight line, facing look, shield down. */
        GO,
        /** Hit the fire on the floor block at look, so that it goes out; shield down. */
        DOUSE
    }

    /** {@code sneak}: the sneak key is down in this tick, whatever is done. {@code target}: the blaze meant (its id), or -1. */
    public record Act(Do what, boolean sneak, int target, double lookX, double lookY, double lookZ, double goX, double goZ) { }

    /** What is in the way of the sword: the slabs, both sides of the gap, the spawner, the two bricks in the near corners; from, to (a, y, c). */
    private static final double[][] SOLID = {{-3.5, 1.5, -1.5, -2.5, 9, 1.5}, {-3.5, 0, 1.5, -2.5, 9, 9}, {-3.5, 0, -9, -2.5, 9, -1.5},
        {-0.5, 0, -0.5, 0.5, 1, 0.5}, {-2.5, 0, 1.5, -1.5, 1, 2.5}, {-2.5, 0, -2.5, -1.5, 1, -1.5}};

    private final Room room;
    /** Blaze -> the tick it was first seen lit. */
    private final Map<Integer, Integer> litSince = new HashMap<>();
    private int t, shown, target = -1;
    /** Me, in the room's frame. */
    private double a, c;

    private boolean roofed;

    public BlazeFight(Room room) { this.room = room; }

    /** The room has its roof, two blocks over the floor: what is higher stands on it, out of reach and out of sight. */
    public void roofed() { roofed = true; }

    /** @param rods the places of the rods lying about (x, y, z)
     *  @param fires the middles of the floor blocks that burn (x, y, z); balls that hit the floor leave them, and they burn the rods too */
    public Act tick(Me me, List<Blaze> blazes, List<Ball> balls, List<double[]> rods, List<double[]> fires) {
        t++;
        a = in(me.x(), me.z()); c = side(me.x(), me.z());
        Set<Integer> here = new HashSet<>();
        List<Blaze> inside = new ArrayList<>();
        Blaze guest = null;
        for (Blaze b : blazes) {
            double ba = in(b.x(), b.z()), bc = side(b.x(), b.z());
            if (Math.abs(b.y() - room.y() - 1) > 2.5 || Math.abs(bc) > 2.6 || ba > 2.6 || ba < -4.6) continue;   // (outside: it can't get at the bot)
            if (roofed && b.y() - room.y() > 1.9) continue;   // (it was shown the bot for ever, to pull it to the gap)
            // (beside the cell or on its roof it is behind a wall: struck at, it kept the bot busy for 17 minutes)
            if (ba < -3.5 && (Math.abs(bc) > 1.5 || b.y() - room.y() > 1.9 || b.y() - room.y() < -0.9)) continue;
            if (ba < -3.5) guest = b; else inside.add(b);
            here.add(b.id());
            if (b.lit()) litSince.putIfAbsent(b.id(), t); else litSince.remove(b.id());
        }
        litSince.keySet().retainAll(here);
        boolean home = a < -3.8;

        double[] threat = threat(me, inside, balls, !home);
        if (threat != null) return act(Do.SHIELD, !home && under(a), -1, threat, a, c);
        if (guest != null) return guest(me, guest, home);
        double[] fire = fire(fires, home);
        if (fire != null) return act(Do.DOUSE, !home && under(a), -1, fire, a, c);
        if (!home) return inside.isEmpty() && !rods.isEmpty() ? fetch(me, rods) : walk(me, STAND, 0);

        Blaze b = null;
        double[] aim = null;
        double bs = Double.POSITIVE_INFINITY;
        for (Blaze o : inside) {
            double[] p = aim(a, EYE, c, o);
            double s = Math.hypot(in(o.x(), o.z()) - a, side(o.x(), o.z()) - c) - (o.id() == target ? 0.5 : 0) + (p == null ? 10 : 0);
            if (s < bs) { bs = s; b = o; aim = p; }
        }
        if (b == null) {
            target = -1;
            if (!rods.isEmpty() && me.health() >= CAREFUL) return fetch(me, rods);
            return act(Do.WAIT, false, -1, world(0, room.y() + 1, 0), a, c);
        }
        target = b.id();
        double bc = side(b.x(), b.z());
        // (behind the spawner it would walk straight against it)
        double want = in(b.x(), b.z()) > 0.3 && Math.abs(bc) < 0.9 ? Math.copySign(SIDE, bc) : Math.max(-SIDE, Math.min(SIDE, bc));
        if (aim != null && me.ready()) return act(Do.HIT, false, b.id(), world(aim[0], room.y() + aim[1], aim[2]), a, c);
        double[] at = {b.x(), b.y() + 0.5, b.z()};
        if (aim != null || Math.abs(want - c) > SLACK || Math.abs(a - STAND) > 0.12) return act(Do.GO, false, b.id(), at, STAND, want);
        if (me.health() < CAREFUL || loaded(inside)) return act(Do.WAIT, false, b.id(), at, a, c);
        shown = (shown + 1) % (SHOW + HIDE);
        return act(Do.SHIELD, shown < SHOW, b.id(), at, a, c);
    }

    /** Whether one would shoot at once if it saw the bot: some go dark after a while out of sight, but not all, so not for long. */
    private boolean loaded(List<Blaze> inside) {
        for (Blaze b : inside) {
            int lit = t - litSince.getOrDefault(b.id(), t);
            if (lit > CHARGE - RAISE && lit < PATIENCE) return true;
        }
        return false;
    }

    /** The nearest fire that can be put out from here: a free way to the middle of the block, on the floor. */
    private double[] fire(List<double[]> fires, boolean standing) {
        double[] best = null;
        double bd = 4.2, eye = standing ? EYE : LOW;
        for (double[] f : fires) {
            double[] p = {in(f[0], f[2]), 0.05, side(f[0], f[2])};
            double d = Math.sqrt((p[0] - a) * (p[0] - a) + eye * eye + (p[2] - c) * (p[2] - c));
            if (d >= bd || blocked(a, eye, c, p)) continue;
            bd = d;
            best = new double[] {f[0], room.y() + 0.05, f[2]};
        }
        return best;
    }

    /** One that came into being in the cell itself: hit it, the shield up in between; from the room first go back to it. */
    private Act guest(Me me, Blaze b, boolean home) {
        double[] p = aim(a, home ? EYE : LOW, c, b);
        if (p == null && !home) return walk(me, STAND, 0);
        if (p == null) p = new double[] {in(b.x(), b.z()), b.y() - room.y() + 1, side(b.x(), b.z())};
        return act(me.ready() ? Do.HIT : Do.SHIELD, !home, b.id(), world(p[0], room.y() + p[1], p[2]), a, c);
    }

    /** Where to hold the shield now: a ball that comes, or, in the open, a blaze about to shoot; null if nowhere. */
    private double[] threat(Me me, List<Blaze> inside, List<Ball> balls, boolean open) {
        double[] threat = null;
        double soonest = RAISE;
        for (Ball b : balls) {
            double in = arrives(me, b);
            if (in < soonest) { soonest = in; threat = new double[] {b.x(), b.y(), b.z()}; }
        }
        if (threat == null && open) for (Blaze b : inside) {
            double in = CHARGE - (t - litSince.getOrDefault(b.id(), t));
            if (in < soonest && in > -30) { soonest = in; threat = new double[] {b.x(), b.y() + 1.2, b.z()}; }
        }
        return threat;
    }

    private Act fetch(Me me, List<double[]> rods) {
        double[] rod = null;
        double best = Double.POSITIVE_INFINITY;
        for (double[] r : rods) {
            double d = Math.hypot(r[0] - me.x(), r[2] - me.z());
            if (d < best) { best = d; rod = r; }
        }
        return walk(me, in(rod[0], rod[2]), side(rod[0], rod[2]));
    }

    /** A step on the way to a place, round the spawner, sneaking where the slabs are. */
    private Act walk(Me me, double ga, double gc) {
        int[] from = free(a, c), to = free(ga, gc);
        double na = to[0], nc = to[1];
        if (Arrays.equals(from, to)) {   // (the place itself, but not into a wall)
            na = Math.max(na - 0.2, Math.min(na + 0.2, ga));
            nc = Math.max(nc - 0.2, Math.min(nc + 0.2, gc));
        } else {
            int[] n = next(from, to);
            na = n[0]; nc = n[1];
        }
        return act(Do.GO, under(a) || na < -2 && a > -2.6, -1, world(0, room.y() + 1, 0), na, nc);
    }

    /** Whether a standing player would have the slabs in his head there (with the ticks it takes to get down). */
    static boolean under(double a) { return a > -4.05 && a < -2.1; }

    private static boolean open(int a, int c) {
        if (a < -2) return a >= -4 && Math.abs(c) <= 1;
        return a <= 2 && Math.abs(c) <= 2 && (a != 0 || c != 0) && !(a == -2 && Math.abs(c) == 2);
    }

    /** The block to stand on nearest to a place. */
    private static int[] free(double a, double c) {
        int[] best = null;
        double bd = Double.POSITIVE_INFINITY;
        for (int i = -4; i <= 2; i++) for (int j = -2; j <= 2; j++) {
            double d = Math.hypot(i - a, j - c);
            if (open(i, j) && d < bd) { bd = d; best = new int[] {i, j}; }
        }
        return best;
    }

    /** The first block on a shortest way from one to another. */
    private static int[] next(int[] from, int[] to) {
        int[][] steps = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        boolean[][] seen = new boolean[7][5];
        ArrayDeque<int[]> q = new ArrayDeque<>();   // (backwards, so that the way out of the queue is the next step)
        q.add(to);
        seen[to[0] + 4][to[1] + 2] = true;
        while (!q.isEmpty()) {
            int[] p = q.poll();
            for (int[] s : steps) {
                int i = p[0] + s[0], j = p[1] + s[1];
                if (!open(i, j) || seen[i + 4][j + 2]) continue;
                if (i == from[0] && j == from[1]) return p;
                seen[i + 4][j + 2] = true;
                q.add(new int[] {i, j});
            }
        }
        return from;
    }

    /** A point of the blaze (a, height over the floor, c) that the sword reaches from there, the eyes so high; null if none. */
    private double[] aim(double a, double eye, double c, Blaze b) {
        double ba = in(b.x(), b.z()), bc = side(b.x(), b.z()), by = b.y() - room.y();
        double[] best = null;
        double bd = REACH;
        for (double h = 0.1; h < 1.75; h += 0.2) for (double s = -0.2; s < 0.25; s += 0.2) {
            double[] p = {ba > a ? ba - 0.2 : ba + 0.2, by + h, bc + s};   // (a little inside its near face, so that a small error still hits)
            double d = Math.sqrt((p[0] - a) * (p[0] - a) + (p[1] - eye) * (p[1] - eye) + (p[2] - c) * (p[2] - c));
            if (d >= bd || blocked(a, eye, c, p)) continue;
            bd = d;
            best = p;
        }
        return best;
    }

    private static boolean blocked(double a, double y, double c, double[] p) {
        double[] o = {a, y, c};
        for (double[] s : SOLID) {
            double from = 0, to = 1;
            for (int k = 0; k < 3 && from <= to; k++) {
                double d = p[k] - o[k], lo = s[k] - 0.03, hi = s[k + 3] + 0.03;
                if (Math.abs(d) < 1e-9) { if (o[k] < lo || o[k] > hi) to = -1; continue; }
                double u = (lo - o[k]) / d, v = (hi - o[k]) / d;
                from = Math.max(from, Math.min(u, v));
                to = Math.min(to, Math.max(u, v));
            }
            if (from <= to) return true;
        }
        return false;
    }

    private double in(double x, double z) { return room.in(x, z); }
    private double side(double x, double z) { return room.side(x, z); }
    private double[] world(double a, double y, double c) { return room.world(a, y, c); }

    private Act act(Do what, boolean sneak, int id, double[] look, double ga, double gc) {
        double[] g = world(ga, 0, gc);
        return new Act(what, sneak, id, look[0], look[1], look[2], g[0], g[2]);
    }

    /** Ticks until the ball is at the player, if it comes near at all. */
    static double arrives(Me me, Ball b) {
        double dx = me.x() - b.x(), dy = me.y() + 0.9 - b.y(), dz = me.z() - b.z(), v = Math.sqrt(b.vx() * b.vx() + b.vy() * b.vy() + b.vz() * b.vz());
        double d = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (d < 1.5) return 0;
        if (v < 1e-3) return Double.POSITIVE_INFINITY;
        double along = (dx * b.vx() + dy * b.vy() + dz * b.vz()) / v;
        if (along <= 0 || Math.sqrt(Math.max(0, d * d - along * along)) > 1.8) return Double.POSITIVE_INFINITY;
        return along / Math.max(v, 0.5);
    }
}
