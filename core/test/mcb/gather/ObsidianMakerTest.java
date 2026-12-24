package mcb.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Random;
import java.util.Set;
import mcb.gather.CellBuilder.Kind;
import mcb.gather.ObsidianMaker.Do;
import mcb.gather.ObsidianMaker.Op;
import mcb.gather.ObsidianMaker.Site;
import mcb.gather.PortalPlan.Cell;
import org.junit.jupiter.api.Test;

/**
 * The obsidian maker played out tick by tick on made-up lava pools. Water and lava are the game's: FlowingFluid, LavaFluid and
 * LiquidBlock of 26.2 written out from the bytecode with their scheduled ticks (overworld pace, slopes, sources from two sources, lava's
 * odd slow tick). Drops and the player are boxes with the game's gravity, drag and currents; a drop that touches lava is gone.
 *
 * <p>Not modelled: random spread of fire, mobs and other players, gravel, food and tool wear, unloaded chunks, server lag, a
 * walker that slips (it goes from cell middle to cell middle, by the shortest way whether or not lava is beside it, and holds
 * against the current; as the real client it drops what it does when lava comes up to it), drops that merge or despawn, blocks
 * that are not full or hold water, an enchanted pickaxe. Pools the client would refuse (ObsidianMaker.look) are played too.
 */
class ObsidianMakerTest {
    static final int AIR = 0, STONE = 1, COBBLE = 2, OBSIDIAN = 3, PLANT = 4, BEDROCK = 5, ICE = 6, WATER = 16, LAVA = 32, FALL = 64, SOURCE = 128;
    static final int[][] D = {{0, -1, 0}, {0, 0, -1}, {0, 0, 1}, {-1, 0, 0}, {1, 0, 0}, {0, 1, 0}};

    /** A drop: an item entity 0.25 wide. */
    static final class Item { double x, y, z, vx, vy, vz; int age; boolean ground; }

    static final class Sim implements ObsidianMaker.View {
        static final int NX = 56, NY = 36, NZ = 56;
        final byte[] m = new byte[NX * NY * NZ];
        final Random r;
        long now;
        double x, y, z, vx, vy, vz;
        boolean ground = true, full = true, rough;
        final List<Item> items = new ArrayList<>();
        int wetDigs, holes, got, burnt, inLava, edge, pours, floods, broken, opCount, placed, lostToStone, dropped, missed;
        StringBuilder log;

        Sim(long seed) { r = new Random(seed); }

        // -------------------------------------------------------------------------------------------- the world

        static int i(int a, int b, int c) { return (a * NZ + c) * NY + b; }
        static boolean in(int a, int b, int c) { return a >= 0 && b >= 0 && c >= 0 && a < NX && b < NY && c < NZ; }
        int g(int a, int b, int c) { return in(a, b, c) ? m[i(a, b, c)] & 0xff : b >= NY ? AIR : BEDROCK; }
        static boolean solid(int s) { return s < 16 && s != AIR && s != PLANT; }
        static int fluid(int s) { return s < 16 ? 0 : s & (WATER | LAVA); }
        static int amount(int s) { return s & 15; }
        static boolean source(int s) { return s >= 16 && (s & SOURCE) != 0; }
        static boolean falling(int s) { return s >= 16 && (s & FALL) != 0; }

        @Override public Kind at(int a, int b, int c) {
            int s = g(a, b, c);
            if (!in(a, b, c) && b < NY) return Kind.UNKNOWN;
            return switch (s) { case AIR -> Kind.AIR; case STONE, ICE -> Kind.WEAK; case COBBLE -> Kind.STRONG; case OBSIDIAN -> Kind.OBSIDIAN; case PLANT -> Kind.PLANT; case BEDROCK -> Kind.FIXED;
                default -> fluid(s) == WATER ? Kind.WATER : source(s) ? Kind.LAVA : Kind.FLOW; };
        }
        @Override public boolean source(int a, int b, int c) { int s = g(a, b, c); return fluid(s) == WATER && source(s); }
        @Override public List<Cell> drops() { List<Cell> l = new ArrayList<>(); for (Item t : items) l.add(new Cell((int) Math.floor(t.x), (int) Math.floor(t.y + 0.05), (int) Math.floor(t.z))); return l; }

        // ------------------------------------------------------------------------------------------- the fluids

        record Tick(long at, long n, int x, int y, int z, int type) { }
        final PriorityQueue<Tick> queue = new PriorityQueue<>((a, b) -> a.at != b.at ? Long.compare(a.at, b.at) : Long.compare(a.n, b.n));
        final Set<Long> queued = new HashSet<>();
        long serial;

        static int type(int s) { return fluid(s) | (source(s) ? 1 : 0); }
        void schedule(int a, int b, int c, int type, int delay) { if (queued.add((long) i(a, b, c) << 8 | type)) queue.add(new Tick(now + delay, serial++, a, b, c, type)); }
        static int delay(int f) { return f == WATER ? 5 : 30; }
        static int drop(int f) { return f == WATER ? 1 : 2; }

        /** Level.setBlock with its updates: the new block's onPlace, the neighbours' neighborChanged, then their updateShape. */
        void put(int a, int b, int c, int s) {
            if (!in(a, b, c) || g(a, b, c) == s) return;
            m[i(a, b, c)] = (byte) s;
            changed(a, b, c);
            for (int[] d : new int[][] {{-1, 0, 0}, {1, 0, 0}, {0, -1, 0}, {0, 1, 0}, {0, 0, -1}, {0, 0, 1}}) changed(a + d[0], b + d[1], c + d[2]);
            for (int[] d : D) {
                int n = g(a + d[0], b + d[1], c + d[2]);
                if (fluid(n) != 0 && (source(n) || source(g(a, b, c)))) schedule(a + d[0], b + d[1], c + d[2], type(n), delay(fluid(n)));
            }
        }

        /** LiquidBlock.onPlace and neighborChanged. */
        void changed(int a, int b, int c) {
            int s = g(a, b, c);
            if (fluid(s) == 0) return;
            if (fluid(s) == LAVA) for (int[] d : new int[][] {{0, 1, 0}, {0, 0, -1}, {0, 0, 1}, {-1, 0, 0}, {1, 0, 0}})
                if (fluid(g(a + d[0], b + d[1], c + d[2])) == WATER) { put(a, b, c, source(s) ? OBSIDIAN : COBBLE); return; }
            schedule(a, b, c, type(s), delay(fluid(s)));
        }

        /** FlowingFluid.getNewLiquid. */
        int fresh(int f, int a, int b, int c) {
            int best = 0, src = 0;
            for (int k = 1; k <= 4; k++) {
                int n = g(a + D[k][0], b, c + D[k][2]);
                if (fluid(n) != f) continue;
                if (source(n)) src++;
                best = Math.max(best, amount(n));
            }
            int u = g(a, b - 1, c);
            if (f == WATER && src >= 2 && (solid(u) || fluid(u) == WATER && source(u))) return WATER | SOURCE | 8;
            if (fluid(g(a, b + 1, c)) == f) return f | FALL | 8;
            best -= drop(f);
            return best <= 0 ? AIR : f | best;
        }

        boolean through(int f, int to) { return !(fluid(to) == f && source(to)) && !solid(to); }
        static double height(int s, int above) { return fluid(s) == 0 ? 0 : fluid(above) == fluid(s) ? 1 : amount(s) / 9.0; }
        /** FluidState.canBeReplacedWith. */
        boolean replaced(int a, int b, int c, int f, boolean downwards) {
            int s = g(a, b, c);
            if (fluid(s) == 0) return true;
            return fluid(s) == WATER ? downwards && f != WATER : height(s, g(a, b + 1, c)) >= 0.44444445 && f == WATER;
        }

        void spreadTo(int a, int b, int c, int s, boolean downwards) {
            int o = g(a, b, c);
            if (fluid(s) == LAVA && downwards && fluid(o) == WATER) { if (source(o)) lostToStone++; put(a, b, c, STONE); return; }
            put(a, b, c, s);
        }

        boolean waterHole(int f, int a, int b, int c) { int u = g(a, b - 1, c); return !solid(u); }

        void fluidTick(Tick t) {
            int s = g(t.x, t.y, t.z);
            if (type(s) != t.type) return;
            int f = fluid(s);
            if (!source(s)) {
                int n = fresh(f, t.x, t.y, t.z), d = delay(f);
                if (n == AIR) { put(t.x, t.y, t.z, AIR); s = AIR; }
                else if (n != s) {
                    if (f == LAVA && !falling(n) && !falling(s) && height(n, g(t.x, t.y + 1, t.z)) > height(s, g(t.x, t.y + 1, t.z)) && r.nextInt(4) != 0) d *= 4;   // LavaFluid.getSpreadDelay
                    put(t.x, t.y, t.z, n);
                    s = n;
                    schedule(t.x, t.y, t.z, type(n), d);
                }
            }
            if (fluid(s) != 0) spread(f, s, t.x, t.y, t.z);
        }

        void spread(int f, int s, int a, int b, int c) {
            int u = g(a, b - 1, c);
            if (in(a, b - 1, c) && through(f, u)) {
                int n = fresh(f, a, b - 1, c);
                if (replaced(a, b - 1, c, n == AIR ? f : fluid(n), true)) {
                    spreadTo(a, b - 1, c, n, true);
                    int near = 0;
                    for (int k = 1; k <= 4; k++) { int q = g(a + D[k][0], b, c + D[k][2]); if (fluid(q) == f && source(q)) near++; }
                    if (near >= 3) sides(f, s, a, b, c);
                    return;
                }
            }
            if (source(s) || !waterHole(f, a, b, c)) sides(f, s, a, b, c);
        }

        void sides(int f, int s, int a, int b, int c) {
            int left = falling(s) ? 7 : amount(s) - drop(f);
            if (left <= 0) return;
            int least = 1000;
            int[] to = new int[5];
            for (int k = 1; k <= 4; k++) {
                int x1 = a + D[k][0], z1 = c + D[k][2], n = g(x1, b, z1);
                if (!in(x1, b, z1) || !through(f, n)) continue;
                int put = fresh(f, x1, b, z1);
                int d = waterHole(f, x1, b, z1) ? 0 : slope(f, x1, b, z1, 1, k);
                if (d < least) to = new int[5];
                if (d <= least) { if (replaced(x1, b, z1, f, false)) to[k] = put; least = d; }
            }
            for (int k = 1; k <= 4; k++) if (to[k] != 0) spreadTo(a + D[k][0], b, c + D[k][2], to[k], false);
        }

        /** FlowingFluid.getSlopeDistance; k: the way it came. */
        int slope(int f, int a, int b, int c, int d, int k) {
            int best = 1000;
            for (int j = 1; j <= 4; j++) {
                if (D[j][0] == -D[k][0] && D[j][2] == -D[k][2]) continue;
                int x1 = a + D[j][0], z1 = c + D[j][2];
                if (!in(x1, b, z1) || !through(f, g(x1, b, z1))) continue;
                if (waterHole(f, x1, b, z1)) return d;
                if (d < (f == WATER ? 4 : 2)) best = Math.min(best, slope(f, x1, b, z1, d + 1, j));
            }
            return best;
        }

        /** FlowingFluid.getFlow. */
        double[] flow(int a, int b, int c) {
            int s = g(a, b, c), f = fluid(s);
            double fx = 0, fz = 0, fy = 0;
            for (int k = 1; k <= 4; k++) {
                int n = g(a + D[k][0], b, c + D[k][2]);
                if (fluid(n) != 0 && fluid(n) != f) continue;
                double h = amount(fluid(n) == 0 ? 0 : n) / 9.0, d = 0;
                if (h == 0) {
                    int u = g(a + D[k][0], b - 1, c + D[k][2]);
                    if (!solid(n) && fluid(u) == f) d = amount(s) / 9.0 - (amount(u) / 9.0 - 0.8888889);
                } else d = amount(s) / 9.0 - h;
                fx += D[k][0] * d;
                fz += D[k][2] * d;
            }
            double l = Math.hypot(fx, fz);
            if (falling(s)) for (int k = 1; k <= 4; k++) if (solid(g(a + D[k][0], b, c + D[k][2])) || solid(g(a + D[k][0], b + 1, c + D[k][2]))) {
                if (l > 1e-4) { fx /= l; fz /= l; }
                fy = -6;
                break;
            }
            l = Math.sqrt(fx * fx + fy * fy + fz * fz);
            return l < 1e-4 ? new double[3] : new double[] {fx / l, fy / l, fz / l};
        }

        // ------------------------------------------------------------------------------------------- the bodies

        /** What a fluid does to a box: its depth over the box's bottom, and the current. */
        double[] wade(int f, double bx, double by, double bz, double w, double h) {
            double depth = 0, cx = 0, cy = 0, cz = 0;
            int n = 0;
            for (int a = (int) Math.floor(bx - w + 0.001); a < bx + w - 0.001; a++) for (int c = (int) Math.floor(bz - w + 0.001); c < bz + w - 0.001; c++) for (int b = (int) Math.floor(by + 0.001); b < by + h - 0.001; b++) {
                int s = g(a, b, c);
                if (fluid(s) != f) continue;
                double top = b + height(s, g(a, b + 1, c));
                if (top < by + 0.001) continue;
                depth = Math.max(depth, top - by);
                double[] q = flow(a, b, c);
                double k = depth < 0.4 ? depth : 1;
                cx += q[0] * k; cy += q[1] * k; cz += q[2] * k; n++;
            }
            return new double[] {depth, cx, cy, cz, n};
        }

        boolean hits(double bx, double by, double bz, double w, double h) {
            for (int a = (int) Math.floor(bx - w + 1e-6); a < bx + w - 1e-6; a++) for (int c = (int) Math.floor(bz - w + 1e-6); c < bz + w - 1e-6; c++) for (int b = (int) Math.floor(by + 1e-6); b < by + h - 1e-6; b++) if (solid(g(a, b, c))) return true;
            return false;
        }

        void itemTick(Item t) {
            t.age++;
            double[] q = wade(WATER, t.x, t.y, t.z, 0.125, 0.25);
            if (q[4] > 0) {
                double l = Math.sqrt(q[1] * q[1] + q[2] * q[2] + q[3] * q[3]);
                if (l > 0.003) { t.vx += 0.014 * q[1] / l; t.vy += 0.014 * q[2] / l; t.vz += 0.014 * q[3] / l; }
            }
            if (q[0] > 0.1) { t.vx *= 0.99; t.vz *= 0.99; if (t.vy < 0.06) t.vy += 5e-4; } else t.vy -= 0.04;
            t.ground = false;
            if (hits(t.x, t.y + t.vy, t.z, 0.125, 0.25)) { if (t.vy < 0) { t.ground = true; t.y = Math.ceil(t.y + t.vy - 1e-9) - (t.y + t.vy > Math.ceil(t.y + t.vy - 1e-9) ? 0 : 0); if (hits(t.x, t.y, t.z, 0.125, 0.25)) t.y = Math.ceil(t.y); } t.vy = 0; } else t.y += t.vy;
            if (hits(t.x + t.vx, t.y, t.z, 0.125, 0.25)) t.vx = 0; else t.x += t.vx;
            if (hits(t.x, t.y, t.z + t.vz, 0.125, 0.25)) t.vz = 0; else t.z += t.vz;
            double drag = t.ground ? 0.98 * 0.6 : 0.98;
            t.vx *= drag; t.vz *= drag; t.vy *= 0.98;
        }

        /** The player standing about: falls, and is carried by currents (travelInWater: 0.8 of the speed is kept). */
        void playerTick(boolean held) {
            double[] q = wade(WATER, x, y, z, 0.3, 1.8);
            if (q[4] > 0) { vx += 0.014 * q[1] / q[4]; vz += 0.014 * q[3] / q[4]; }
            if (held) { vx = 0; vz = 0; }
            if (hits(x + vx, y, z, 0.3, 1.8)) vx = 0; else x += vx;
            if (hits(x, y, z + vz, 0.3, 1.8)) vz = 0; else z += vz;
            double f = q[0] > 0 ? 0.8 : ground ? 0.546 : 0.91;
            vx *= f; vz *= f;
            vy = q[0] > 0 ? vy * 0.8 - 0.02 : (vy - 0.08) * 0.98;
            ground = hits(x, y + vy, z, 0.3, 1.8);
            if (ground) { if (y != Math.floor(y)) y = Math.max(Math.floor(y), Math.ceil(y + vy - 1e-9)); vy = 0; } else y += vy;
            if (wade(LAVA, x, y, z, 0.3, 1.8)[4] > 0) inLava++;
        }

        void tick(boolean held) {
            now++;
            for (Tick t; (t = queue.peek()) != null && t.at <= now; ) { queue.poll(); queued.remove((long) i(t.x, t.y, t.z) << 8 | t.type); fluidTick(t); }
            playerTick(held);
            for (var it = items.iterator(); it.hasNext(); ) {
                Item t = it.next();
                itemTick(t);
                if (wade(LAVA, t.x, t.y, t.z, 0.125, 0.25)[4] > 0) { it.remove(); burnt++; if (log != null) log.append("      a drop burnt at ").append((int) t.x).append(' ').append((int) t.y).append(' ').append((int) t.z).append('\n'); continue; }
                if (t.age >= 10 && Math.abs(t.x - x) < 1.425 && Math.abs(t.z - z) < 1.425 && t.y + 0.25 > y - 0.5 && t.y < y + 2.3) { it.remove(); got++; }
            }
        }
        void run(int n, boolean held) { for (int k = 0; k < n; k++) { tick(held); if (watch && danger()) throw new Dropped(); } }

        /** The client looks each tick whether lava or fire has come up to the player, drops what it does then and asks again (an operation given with lava there
         *  already is done). */
        static final class Dropped extends RuntimeException { Dropped() { super(null, null, false, false); } }
        boolean watch;
        boolean danger() { return CellBuilder.danger(this, new Cell((int) Math.floor(x), (int) Math.floor(y + 0.01), (int) Math.floor(z))); }
        /** As {@link #act}, by such a client; true too if it was dropped. */
        boolean client(Op o) { return client(o, 0); }
        boolean client(Op o, int lag) {
            watch = !danger();
            try { run(lag, false); return act(o); } catch (Dropped e) { dropped++; if (log != null) log.append("    dropped\n"); return true; } finally { watch = false; }
        }

        /** Straight there at a walk, through what is in the way (away from lava: NetherRun.straight): 3 s at most. */
        boolean straight(Cell to) {
            for (int t = 0; t < 60; t++) {
                double ex = to.x() + 0.5 - x, ez = to.z() + 0.5 - z, l = Math.hypot(ex, ez);
                if (l < 0.3 && ground) return true;
                if (to.y() > y && l < 1.3) y = to.y();
                double k = Math.min(l, 0.2) / Math.max(l, 1e-9);
                if (!hits(x + ex * k, y, z, 0.3, 1.8)) x += ex * k;
                if (!hits(x, y, z + ez * k, 0.3, 1.8)) z += ez * k;
                tick(true);
            }
            return false;
        }

        // --------------------------------------------------------------------------------------- the operations

        /** What the crosshair is on (BlockGetter.clip), looked for in small steps: {cell, cell before it} or null. {@code sources}: stops at those too. */
        int[][] look(double tx, double ty, double tz, boolean sources) {
            double ex = x, ey = y + 1.62, ez = z, l = Math.sqrt((tx - ex) * (tx - ex) + (ty - ey) * (ty - ey) + (tz - ez) * (tz - ez));
            int[] last = null;
            for (double t = 0; t <= 4.5; t += 0.004) {
                double px = ex + (tx - ex) / l * t, py = ey + (ty - ey) / l * t, pz = ez + (tz - ez) / l * t;
                int[] c = {(int) Math.floor(px), (int) Math.floor(py), (int) Math.floor(pz)};
                int s = g(c[0], c[1], c[2]);
                if (solid(s) || s == PLANT || sources && source(s) && py - c[1] <= height(s, g(c[0], c[1] + 1, c[2]))) return new int[][] {c, last};
                if (last == null || c[0] != last[0] || c[1] != last[1] || c[2] != last[2]) last = c;
            }
            return null;
        }

        static boolean is(int[] a, Cell c) { return a != null && a[0] == c.x() && a[1] == c.y() && a[2] == c.z(); }

        /** Does it as the client would; false: it did not take. */
        boolean act(Op o) {
            Cell c = o.cell();
            switch (o.what()) {
                case WALK -> { return o.why().equals(CellBuilder.AWAY) ? straight(c) : walk(c); }
                case WAIT -> { run(o.ticks(), false); return true; }
                case REFILL -> { run(400, true); full = true; return true; }
                case POUR -> {
                    run(4, false);
                    int[][] h = look(o.ax(), o.ay(), o.az(), false);
                    if (!full || h == null || !is(h[0], o.against()) || !is(h[1], c)) { missed++; return false; }
                    if (solid(g(c.x(), c.y(), c.z()))) return false;
                    full = false; pours++;
                    if (o.why().startsWith("water over")) floods++;
                    put(c.x(), c.y(), c.z(), WATER | SOURCE | 8);
                    run(1, false);
                    return true;
                }
                case SCOOP -> {
                    run(4, false);
                    int[][] h = look(o.ax(), o.ay(), o.az(), true);
                    if (full || h == null) return false;
                    int s = g(h[0][0], h[0][1], h[0][2]);
                    assertTrue(fluid(s) != LAVA, "scooped lava, " + o);
                    if (!is(h[0], c) || fluid(s) != WATER) return false;
                    full = true;
                    put(c.x(), c.y(), c.z(), AIR);
                    run(1, false);
                    return true;
                }
                case PLACE -> {
                    run(4, false);
                    if (solid(g(c.x(), c.y(), c.z())) || !solid(g(o.against().x(), o.against().y(), o.against().z()))) return false;
                    put(c.x(), c.y(), c.z(), COBBLE); placed++;
                    return true;
                }
                case BREAK -> {
                    int s = g(c.x(), c.y(), c.z());
                    run(3, false);
                    int need = s == OBSIDIAN ? 188 : 20;
                    double done = 0;
                    for (int t = 0; t < 1200 && done < need; t++) {
                        run(1, false);
                        double dx = Math.max(Math.max(c.x() - x, x - c.x() - 1), 0), dy = Math.max(Math.max(c.y() - y - 1.62, y + 1.62 - c.y() - 1), 0), dz = Math.max(Math.max(c.z() - z, z - c.z() - 1), 0);
                        if (dx * dx + dy * dy + dz * dz > 4.5 * 4.5) return false;
                        int e = g((int) Math.floor(x), (int) Math.floor(y + 1.62), (int) Math.floor(z));
                        done += (ground ? 1 : 0.2) * (fluid(e) == WATER ? 0.2 : 1);
                    }
                    if (done < need) return false;
                    int u = g(c.x(), c.y() - 1, c.z());
                    put(c.x(), c.y(), c.z(), s == ICE && (solid(u) || fluid(u) != 0) ? WATER | SOURCE | 8 : AIR);   // (IceBlock.playerDestroy)
                    if (s == OBSIDIAN) {
                        broken++;
                        if (o.why().startsWith("beside")) wetDigs++;
                        if (o.why().startsWith("a hole")) holes++;
                        Item t = new Item();
                        t.x = c.x() + 0.25 + r.nextDouble() * 0.5; t.y = c.y() + 0.125 + r.nextDouble() * 0.5; t.z = c.z() + 0.25 + r.nextDouble() * 0.5;
                        t.vx = r.nextDouble() * 0.2 - 0.1; t.vy = 0.2; t.vz = r.nextDouble() * 0.2 - 0.1;
                        items.add(t);
                    }
                    run(1, false);
                    return true;
                }
                default -> throw new IllegalStateException("" + o);
            }
        }

        boolean open(int a, int b, int c) { int s = g(a, b, c); return s == AIR || s == PLANT || fluid(s) == WATER; }

        /** The shortest way on foot that does not touch lava, stepping a block up or down (or falling up to 3); it does not know what is safe. */
        boolean walk(Cell to) {
            for (int again = 0; again < 60; again++) {
                Cell at = new Cell((int) Math.floor(x), (int) Math.floor(y + 0.01), (int) Math.floor(z));
                if (at.equals(to) && again > 0) {   // it stops somewhere on the block, not in its middle
                    double ox = x + r.nextDouble() * 0.6 - 0.3, oz = z + r.nextDouble() * 0.6 - 0.3;
                    if (!hits(ox, y, oz, 0.3, 1.8)) { x = ox; z = oz; }
                    run(2, true);
                    return true;
                }
                if (at.equals(to)) { x = to.x() + 0.5; z = to.z() + 0.5; continue; }
                Map<Cell, Cell> from = new HashMap<>();
                ArrayDeque<Cell> q = new ArrayDeque<>(List.of(at));
                from.put(at, at);
                while (!q.isEmpty() && !from.containsKey(to)) {
                    Cell c = q.poll();
                    for (int k = 1; k <= 4; k++) for (int dy = 1; dy >= -3; dy--) {
                        Cell n = c.add(D[k][0], dy, D[k][2]);
                        if (!open(n.x(), n.y(), n.z()) || !open(n.x(), n.y() + 1, n.z()) || !solid(g(n.x(), n.y() - 1, n.z())) || from.containsKey(n)) continue;
                        boolean free = dy <= 0 || open(c.x(), c.y() + 2, c.z());
                        for (int h = 1; h <= -dy; h++) free &= open(n.x(), n.y() + 1 + h, n.z());
                        if (free) { from.put(n, c); q.add(n); }
                    }
                }
                if (!from.containsKey(to)) { run(20, false); return false; }
                Cell n = to;
                while (!from.get(n).equals(at)) n = from.get(n);
                for (int k = 1; k <= 4; k++) for (int h = 0; k < 5 && h >= -3 && !solid(g(at.x() + D[k][0], at.y() + h, at.z() + D[k][2])); h--) if (fluid(g(at.x() + D[k][0], at.y() + h, at.z() + D[k][2])) == LAVA) { edge++; k = 9; }
                double sx = (n.x() + 0.5 - x) / 5, sz = (n.z() + 0.5 - z) / 5;
                if (n.y() > y) y = n.y();
                for (int t = 0; t < 5; t++) { x += sx; z += sz; run(1, true); }
                x = n.x() + 0.5; z = n.z() + 0.5;
                for (int t = 0; t < 12 && !ground; t++) run(1, true);
            }
            return false;
        }

        Op play(ObsidianMaker b, int want, int max) {
            Op o = null;
            for (int k = 0; k < max; k++) {
                o = b.next(this, x, y, z, want - got, full, false);
                if (log != null) log.append("  ").append(now).append(" at ").append((int) Math.floor(x)).append(' ').append((int) Math.floor(y)).append(' ').append((int) Math.floor(z)).append(" got ").append(got).append(" lie ").append(items.size()).append(": ").append(o).append('\n');
                if (o.what() == Do.DONE || o.what() == Do.STUCK) return o;
                opCount++;
                if (log != null && o.what() == Do.SCOOP) log.append(map(o.cell().y() - 1)).append(map(o.cell().y()));
                int lag = 0;
                if (rough) {
                    lag = r.nextInt(20);
                    int luck = r.nextInt(100);
                    if (luck < 8) { run(lag, false); b.failed(o); continue; }
                    if (luck < 12) { client(o, lag); b.failed(o); continue; }
                    if (luck < 16) { vx += r.nextDouble() * 0.2 - 0.1; vz += r.nextDouble() * 0.2 - 0.1; }
                }
                if (!client(o, lag)) { if (log != null) log.append("    did not take\n"); b.failed(o); }
                if (inLava > 0) return new Op(Do.STUCK, null, null, 0, 0, 0, 0, "IN LAVA after " + o);
            }
            return new Op(Do.STUCK, null, null, 0, 0, 0, 0, "did not end in " + max + " operations");
        }

        String map(int b) {
            StringBuilder sb = new StringBuilder("  y=" + b + "\n");
            for (int c = 8; c < NZ - 8; c++) { sb.append("  "); for (int a = 8; a < NX - 8; a++) { int s = g(a, b, c); sb.append((int) Math.floor(x) == a && (int) Math.floor(z) == c ? 'P' : s < 16 ? ".#%O\"BI".charAt(s) : fluid(s) == WATER ? source(s) ? 'W' : 'w' : source(s) ? 'L' : 'l'); } sb.append('\n'); }
            return sb.toString();
        }
    }

    // ---------------------------------------------------------------------------------------------------- the pools

    static final int G = 14;   // the ground's top block

    enum Pool { LAKE, FLAT_SHALLOW, DEEP, STEEP, CAVE, SCATTERED, UNEVEN, FALLS, CAVE_SEA, SMALL }

    /** Solid up to G (plus a height map), air over it. */
    static Sim ground(long seed, int[][] up) {
        Sim s = new Sim(seed);
        for (int a = 0; a < Sim.NX; a++) for (int c = 0; c < Sim.NZ; c++) for (int b = 0; b <= G + up[a][c]; b++) s.m[Sim.i(a, b, c)] = (byte) (b == 0 ? BEDROCK : STONE);
        return s;
    }

    /** Low hills: the sum of some round bumps. */
    static int[][] hills(Random r, int n, int high) {
        double[][] h = new double[Sim.NX][Sim.NZ];
        for (int k = 0; k < n; k++) {
            double cx = r.nextInt(Sim.NX), cz = r.nextInt(Sim.NZ), w = 3 + r.nextInt(6), t = (r.nextDouble() * 2 - 0.8) * high;
            for (int a = 0; a < Sim.NX; a++) for (int c = 0; c < Sim.NZ; c++) h[a][c] += t * Math.exp(-((a - cx) * (a - cx) + (c - cz) * (c - cz)) / (w * w));
        }
        int[][] o = new int[Sim.NX][Sim.NZ];
        for (int a = 0; a < Sim.NX; a++) for (int c = 0; c < Sim.NZ; c++) o[a][c] = (int) Math.max(-3, Math.min(8, Math.round(h[a][c])));
        return o;
    }

    /** An irregular round pool: lava from {@code top} down, deepest in the middle; everything it touches is closed. */
    static void pool(Sim s, Random r, int cx, int cz, double rad, int top, int deep, int sky) { pool(s, r, cx, cz, rad, top, deep, sky, 0.8); }
    static void pool(Sim s, Random r, int cx, int cz, double rad, int top, int deep, int sky, double slope) {
        double[] wob = new double[12];
        for (int k = 0; k < 12; k++) wob[k] = 0.65 + r.nextDouble() * 0.7;
        for (int a = 2; a < Sim.NX - 2; a++) for (int c = 2; c < Sim.NZ - 2; c++) {
            double d = Math.hypot(a - cx, c - cz), an = (Math.atan2(c - cz, a - cx) / Math.PI + 1) * 6;
            int k = (int) an % 12;
            double e = rad * (wob[k] * (1 - an + Math.floor(an)) + wob[(k + 1) % 12] * (an - Math.floor(an)));
            if (d > e) continue;
            int depth = Math.max(1, (int) Math.round(deep * (1 - d / e * slope) + r.nextDouble() * 0.6 - 0.3));
            for (int b = top + 1; b <= top + sky; b++) s.m[Sim.i(a, b, c)] = AIR;
            for (int b = top; b > top - depth; b--) s.m[Sim.i(a, b, c)] = (byte) (LAVA | SOURCE | 8);
        }
        close(s, top);
    }

    /** No lava source at a side or bottom of which there is air. */
    static void close(Sim s, int top) {
        for (int a = 1; a < Sim.NX - 1; a++) for (int c = 1; c < Sim.NZ - 1; c++) for (int b = 1; b <= top; b++) if (Sim.source(s.g(a, b, c))) for (int k = 0; k < 5; k++) {
            int n = s.g(a + D[k][0], b + D[k][1], c + D[k][2]);
            if (n == AIR || n == PLANT) s.m[Sim.i(a + D[k][0], b + D[k][1], c + D[k][2])] = STONE;
        }
    }

    /** LakeFeature.place of 26.2: 4 to 7 blobs in 16x8x16, lava in the lower half, air in the upper, stone round it. */
    static void lake(Sim s, Random r, int ox, int oy, int oz) {
        boolean[] in = new boolean[2048];
        int n = r.nextInt(4) + 4;
        for (int k = 0; k < n; k++) {
            double w = r.nextDouble() * 6 + 3, h = r.nextDouble() * 4 + 2, l = r.nextDouble() * 6 + 3;
            double cx = r.nextDouble() * (16 - w - 2) + 1 + w / 2, cy = r.nextDouble() * (8 - h - 4) + 2 + h / 2, cz = r.nextDouble() * (16 - l - 2) + 1 + l / 2;
            for (int a = 1; a < 15; a++) for (int c = 1; c < 15; c++) for (int b = 1; b < 7; b++) {
                double dx = (a - cx) / (w / 2), dy = (b - cy) / (h / 2), dz = (c - cz) / (l / 2);
                if (dx * dx + dy * dy + dz * dz < 1) in[(a * 16 + c) * 8 + b] = true;
            }
        }
        for (int a = 0; a < 16; a++) for (int c = 0; c < 16; c++) for (int b = 0; b < 8; b++) {
            if (in[(a * 16 + c) * 8 + b]) { s.m[Sim.i(ox + a, oy + b, oz + c)] = (byte) (b >= 4 ? AIR : LAVA | SOURCE | 8); continue; }
            boolean rim = false;
            for (int[] d : D) { int x = a + d[0], y = b + d[1], z = c + d[2]; rim |= x >= 0 && y >= 0 && z >= 0 && x < 16 && y < 8 && z < 16 && in[(x * 16 + z) * 8 + y]; }
            if (rim && (b < 4 || r.nextInt(2) != 0) && (b < 4 || solidAt(s, ox + a, oy + b, oz + c))) s.m[Sim.i(ox + a, oy + b, oz + c)] = STONE;
        }
    }
    static boolean solidAt(Sim s, int a, int b, int c) { return Sim.solid(s.g(a, b, c)); }

    static Sim make(Pool kind, long seed) {
        Random r = new Random(seed * 31 + kind.ordinal());
        int[][] flat = new int[Sim.NX][Sim.NZ];
        int cx = 26 + r.nextInt(4), cz = 26 + r.nextInt(4);
        Sim s;
        switch (kind) {
            case LAKE -> { s = ground(seed, seed % 3 == 0 ? hills(r, 12, 3) : flat); lake(s, r, cx - 8, G - 3 - r.nextInt(2), cz - 8); }
            case FLAT_SHALLOW -> { s = ground(seed, flat); pool(s, r, cx, cz, 2.6 + r.nextDouble() * 4, G, 1, 4); }
            case DEEP -> { s = ground(seed, flat); pool(s, r, cx, cz, 3 + r.nextDouble() * 5, G, 2 + r.nextInt(5), 4); }
            case STEEP -> { s = ground(seed, flat); pool(s, r, cx, cz, 2.4 + r.nextDouble() * 5, G, 3 + r.nextInt(4), 4, 0); }   // straight walls: lava under every cell
            case UNEVEN -> { s = ground(seed, hills(r, 26, 5)); pool(s, r, cx, cz, 3 + r.nextDouble() * 4, G - r.nextInt(2), 1 + r.nextInt(4), 12); }
            case SMALL -> { s = ground(seed, flat); pool(s, r, cx, cz, 1 + r.nextDouble() * 0.7, G, 1 + r.nextInt(3), 4); }
            case SCATTERED -> {
                s = ground(seed, hills(r, 8, 1));
                for (int k = 0; k < 60; k++) {
                    int a = cx - 7 + r.nextInt(15), c = cz - 7 + r.nextInt(15), b = G + 3;
                    while (s.g(a, b, c) == AIR) b--;
                    if (s.g(a, b, c) != STONE) continue;
                    boolean shut = true;
                    for (int q = 0; q < 5; q++) shut &= solidAt(s, a + D[q][0], b + D[q][1], c + D[q][2]);
                    if (shut) s.m[Sim.i(a, b, c)] = (byte) (LAVA | SOURCE | 8);
                }
            }
            default -> {   // caves: rock, a hollow with a rough floor and a low ceiling
                s = new Sim(seed);
                java.util.Arrays.fill(s.m, (byte) STONE);
                double[][] fl = new double[Sim.NX][Sim.NZ];
                int[][] h = hills(r, 16, 2);
                int tall = 3 + r.nextInt(4);
                double wide = kind == Pool.CAVE_SEA ? 17 : 11 + r.nextInt(5);
                for (int a = 4; a < Sim.NX - 4; a++) for (int c = 4; c < Sim.NZ - 4; c++) {
                    if (Math.hypot(a - 28, (c - 28) * 1.2) > wide + 2 * Math.sin(a * 0.7) + 2 * Math.cos(c * 0.9)) continue;
                    int lo = G + 1 + Math.max(-1, h[a][c]), hi = G + tall + r.nextInt(2);
                    for (int b = lo; b <= hi; b++) s.m[Sim.i(a, b, c)] = AIR;
                }
                int deep = 1 + r.nextInt(kind == Pool.CAVE_SEA ? 6 : 4);
                if (kind == Pool.CAVE_SEA) pool(s, r, cx + 6, cz, 11, G - 1, deep + 1, 3); else pool(s, r, cx, cz, 3 + r.nextDouble() * 3.5, G - r.nextInt(2), deep, 3);
                if (kind == Pool.FALLS) for (int k = 0, made = 0; k < 400 && made < 1 + seed % 2; k++) {   // a spring in the ceiling or a wall, over or beside the pool
                    int a = cx - 8 + r.nextInt(17), c = cz - 8 + r.nextInt(17), b = G + 2 + r.nextInt(tall + 2), open = 0;
                    if (!solidAt(s, a, b, c)) continue;
                    for (int[] d : D) if (s.g(a + d[0], b + d[1], c + d[2]) == AIR) open++;
                    if (open == 1 && !solidAt(s, a, b + 1, c) == false) { s.m[Sim.i(a, b, c)] = (byte) (LAVA | SOURCE | 8); made++; }
                }
            }
        }
        if (seed % 4 == 1) for (int k = 0; k < 60; k++) {
            int a = cx - 12 + r.nextInt(24), c = cz - 12 + r.nextInt(24), b = G + 6;
            while (b > 2 && s.g(a, b, c) == AIR) b--;
            if (solidAt(s, a, b, c) && s.g(a, b + 1, c) == AIR) s.m[Sim.i(a, b + 1, c)] = PLANT;
        }
        for (int a = 1; a < Sim.NX - 1; a++) for (int c = 1; c < Sim.NZ - 1; c++) for (int b = 1; b < Sim.NY - 1; b++) s.changed(a, b, c);
        // the player on dry ground some way off that has a way to the pool's side
        s.x = 1.5; s.y = Sim.NY - 2; s.z = 1.5;
        s.run(400, true);
        List<Cell> spots = new ArrayList<>();
        for (int a = 5; a < Sim.NX - 5; a++) for (int c = 5; c < Sim.NZ - 5; c++) for (int b = G - 3; b < G + 9; b++)
            if (Math.hypot(a - cx, c - cz) < 14 && Math.hypot(a - cx, c - cz) > 6 && ObsidianMaker.safe(s, new Cell(a, b, c))) spots.add(new Cell(a, b, c));
        if (spots.isEmpty()) return null;
        // where most of the ground is (not a ledge of its own)
        Cell best = null;
        int most = 0;
        for (int k = 0; k < 6; k++) {
            Cell p = spots.get(r.nextInt(spots.size()));
            int n = reach(s, p).size();
            if (n > most) { most = n; best = p; }
        }
        s.x = best.x() + 0.5; s.y = best.y(); s.z = best.z() + 0.5;
        s.vx = s.vy = s.vz = 0;
        s.inLava = 0;
        return s;
    }

    static Set<Cell> reach(Sim s, Cell p) {
        Set<Cell> seen = new HashSet<>(Set.of(p));
        ArrayDeque<Cell> q = new ArrayDeque<>(seen);
        while (!q.isEmpty()) { Cell c = q.poll(); for (int k = 1; k <= 4; k++) for (int dy = -1; dy <= 1; dy++) { Cell n = c.add(D[k][0], dy, D[k][2]); if (!seen.contains(n) && ObsidianMaker.safe(s, n)) { seen.add(n); q.add(n); } } }
        return seen;
    }

    /** The open lava sources, as the client would find them. */
    static List<Cell> open(Sim s) {
        List<Cell> l = new ArrayList<>();
        for (int a = 1; a < Sim.NX - 1; a++) for (int c = 1; c < Sim.NZ - 1; c++) for (int b = 1; b < Sim.NY - 1; b++) {
            int u = s.g(a, b + 1, c);
            if (s.at(a, b, c) == Kind.LAVA && (u == AIR || u == PLANT || Sim.fluid(u) == LAVA && !Sim.source(u))) l.add(new Cell(a, b, c));
        }
        return l;
    }

    static String run(Pool kind, long seed, int want, boolean rough, StringBuilder log, int[] sum) {
        Sim s = make(kind, seed);
        if (s == null) return "no ground";
        s.rough = rough;
        List<Cell> lava = open(s);
        Site site = ObsidianMaker.look(s, lava);
        if (log != null) { log.append(site).append('\n'); for (int b = G - 3; b <= G + 3; b++) log.append(s.map(b)); s.log = log; }
        Op end = s.play(new ObsidianMaker(lava), want, 1500);
        if (log != null) for (int b = G - 3; b <= G + 1; b++) log.append(s.map(b));
        sum[0] += s.got; sum[1] += s.burnt; sum[2] += s.now - 400; sum[3] += s.edge; sum[4] += s.lostToStone; sum[5] += s.items.size(); sum[6] += s.broken; sum[7] = Math.max(sum[7], s.opCount); sum[8] += s.full ? 0 : 1; sum[9] += s.floods;
        sum[10] = site.sources(); sum[11] = lava.size(); sum[12] = s.got; sum[13] = s.inLava; sum[14] += s.wetDigs; sum[15] += s.holes; sum[16] += lava.size(); sum[17] = Math.max(sum[17], s.placed);
        return end.what() == Do.DONE && s.got >= want ? "ok" : end.toString();
    }

    @Test void tenFromPools() { pools(Integer.getInteger("pools", 20), false); }

    /** The same with a clumsy client: operations that do nothing or that work but are called failed, up to a second between them, the player nudged. */
    @Test void withMishaps() { pools(Integer.getInteger("pools", 40) / 4, true); }

    static void pools(int seeds, boolean rough) {
        StringBuilder out = new StringBuilder(rough ? "with mishaps:\n" : ""), bad = new StringBuilder();
        for (Pool kind : Pool.values()) {
            int all = 0, ok = 0, enough = 0, good = 0, goodOk = 0;
            int[] sum = new int[20];
            for (int seed = 0; seed < seeds; seed++) {
                String e = run(kind, seed, 10, rough, null, sum);
                if (e.equals("no ground")) continue;
                all++;
                boolean has = sum[11] >= 13, won = e.equals("ok");   // (13: a source or two go into making the pit)
                if (has) { enough++; if (won) ok++; }
                if (sum[10] >= 10) { good++; if (won) goodOk++; }
                String line = "     " + kind + " " + seed + " sources " + sum[11] + " scored " + sum[10] + " got " + sum[12] + ": " + e + "\n";
                if (!won && has) out.append(line);
                if (e.contains("IN LAVA") || e.contains("did not end") || e.contains("6000") || !won && !e.contains("still wanted: ")) bad.append(line);
            }
            out.append(String.format("%-12s 10 obsidian from %d of %d pools with 13+ open sources (scored 10+: %d of %d; %d pools in all, got %d of their %d); dug %d (%d beside water, %d holes for it), burnt %d, left lying %d; %d s and %.1f floods each, most operations %d, steps beside open lava %d, most blocks placed %d%n",
                kind, ok, enough, goodOk, good, all, sum[0], sum[16], sum[6], sum[14], sum[15], sum[1], sum[5], sum[2] / 20 / Math.max(1, all), sum[9] / (double) all, sum[7], sum[3], sum[17]));
            if (sum[4] > 0 || sum[8] > 0) bad.append("     ").append(kind).append(": water lost ").append(sum[4]).append(", not in the bucket at the end ").append(sum[8]).append('\n');
            if (ok < (kind == Pool.FALLS ? rough ? 0.6 : 0.75 : 0.95) * enough || kind == Pool.SMALL && sum[0] < 0.85 * sum[16]) bad.append("     ").append(kind).append(": too few\n");
            if (!rough && sum[1] > 0.02 * sum[6]) bad.append("     ").append(kind).append(": burnt ").append(sum[1]).append('\n');
        }
        System.out.println(out);
        assertEquals("", bad.toString());
    }

    /** A flat floor of stone, its top at G. */
    static Sim flat() {
        Sim s = ground(1, new int[Sim.NX][Sim.NZ]);
        s.x = 10.5; s.y = G + 1; s.z = 10.5;
        return s;
    }

    /** What the simulation is to be believed on: the rules as read from the game. */
    @Test void simKeepsTheRules() {
        // water: 7 cells, one each 5 ticks, and gone at that pace
        Sim s = flat();
        s.put(28, G + 1, 28, WATER | SOURCE | 8);
        s.run(34, true);
        assertEquals(Kind.WATER, s.at(34, G + 1, 28));
        assertEquals(Kind.AIR, s.at(35, G + 1, 28));
        s.run(30, true);
        assertEquals(Kind.WATER, s.at(35, G + 1, 28));
        assertEquals(Kind.AIR, s.at(36, G + 1, 28));
        s.put(28, G + 1, 28, AIR);
        s.run(60, true);
        assertEquals(Kind.AIR, s.at(29, G + 1, 28));
        assertEquals(Kind.AIR, s.at(35, G + 1, 28));
        // lava: 3 cells, 30 ticks each
        s = flat();
        s.put(28, G + 1, 28, LAVA | SOURCE | 8);
        s.run(59, true);
        assertEquals(Kind.FLOW, s.at(29, G + 1, 28));
        assertEquals(Kind.AIR, s.at(30, G + 1, 28));
        s.run(600, true);
        assertEquals(Kind.FLOW, s.at(31, G + 1, 28));
        assertEquals(Kind.AIR, s.at(32, G + 1, 28));
        // water beside a source: obsidian at once; beside what runs: cobblestone
        s.put(28, G + 1, 27, WATER | SOURCE | 8);
        assertEquals(Kind.OBSIDIAN, s.at(28, G + 1, 28));
        assertEquals(Kind.STRONG, s.at(29, G + 1, 27));
        // lava on water: the water below does nothing to it, it runs down and makes stone of the water
        s = flat();
        s.put(28, G, 28, WATER | SOURCE | 8);
        s.put(28, G + 1, 28, LAVA | SOURCE | 8);
        assertEquals(Kind.LAVA, s.at(28, G + 1, 28));
        s.run(31, true);
        assertEquals(Kind.WEAK, s.at(28, G, 28));
        assertEquals(1, s.lostToStone);
        // a current carries the player off at 1.4 blocks a second
        s = flat();
        s.put(8, G + 1, 10, WATER | SOURCE | 8);
        s.run(60, true);
        double x = s.x;
        s.run(20, false);
        assertTrue(s.x - x > 0.9 && s.x - x < 1.7, "carried " + (s.x - x));
        // obsidian dug dry with lava under it: the drop is lost; with water beside it: it is not, and the lava is obsidian
        int burnt = 0;
        for (int k = 0; k < 40; k++) for (boolean wet : new boolean[] {false, true}) {
            s = ground(k, new int[Sim.NX][Sim.NZ]);
            s.x = 10.5; s.y = G + 1; s.z = 10.5;
            for (int a = 12; a <= 13; a++) { s.put(a, G, 10, a == 13 && wet ? WATER | SOURCE | 8 : OBSIDIAN); s.put(a, G - 1, 10, LAVA | SOURCE | 8); }
            assertTrue(s.act(new Op(Do.BREAK, new Cell(12, G, 10), null, 12.5, G + 0.98, 10.5, 0, "")));
            s.run(60, true);
            if (wet) { assertEquals(0, s.burnt); assertEquals(Kind.OBSIDIAN, s.at(12, G - 1, 10)); } else burnt += s.burnt;
        }
        assertTrue(burnt > 30, "burnt " + burnt);
    }

    @Test void withoutWater() {
        Sim s = flat();
        for (int a = 14; a < 18; a++) for (int c = 9; c < 13; c++) s.put(a, G, c, LAVA | SOURCE | 8);
        List<Cell> lava = open(s);
        assertEquals(16, lava.size());
        assertEquals(Do.REFILL, new ObsidianMaker(lava).next(s, s.x, s.y, s.z, 10, false, true).what());
        Op o = new ObsidianMaker(lava).next(s, s.x, s.y, s.z, 10, false, false);
        assertEquals(Do.STUCK, o.what());
        assertTrue(o.why().contains("no water"), o.why());
        assertEquals(Do.DONE, new ObsidianMaker(lava).next(s, s.x, s.y, s.z, 0, true, false).what());
        // a source that lies about is as good
        s.put(8, G, 10, WATER | SOURCE | 8);
        s.full = false;
        Op end = s.play(new ObsidianMaker(lava), 10, 400);
        assertEquals(Do.DONE, end.what(), "" + end);
        assertTrue(s.full && s.got >= 10);
    }

    // ---------------------------------------------------------------------------- faults an independent check found

    /** Plays a pool with ten wanted; {@code each} sees each operation before it is done. */
    static Op play(Sim s, ObsidianMaker b, int max, java.util.function.Consumer<Op> each) {
        for (int k = 0; k < max; k++) {
            Op o = b.next(s, s.x, s.y, s.z, 10 - s.got, s.full, false);
            each.accept(o);
            if (o.what() == Do.DONE || o.what() == Do.STUCK) return o;
            if (!s.client(o)) b.failed(o);
            if (s.inLava > 0) return new Op(Do.STUCK, null, null, 0, 0, 0, 0, "IN LAVA after " + o);
        }
        return new Op(Do.STUCK, null, null, 0, 0, 0, 0, "did not end in " + max + " operations");
    }

    static Sim square() {
        Sim s = flat();
        for (int a = 14; a < 18; a++) for (int c = 9; c < 13; c++) s.put(a, G, c, LAVA | SOURCE | 8);
        return s;
    }

    /** Not next to a lava fall to stop it up: the lava still moves there, and the player's side is in it before it is seen beside the player. */
    @Test void notCloseToLavaFalls() {
        Sim s = make(Pool.FALLS, 438);
        play(s, new ObsidianMaker(open(s)), 400, o -> {
            if (o.what() != Do.WALK || !o.why().contains("spring")) return;
            Cell c = o.cell();
            assertTrue(ObsidianMaker.safe(s, c), "" + o);
            for (int a = -2; a <= 2; a++) for (int d = -2; d <= 2; d++) if (Math.abs(a) + Math.abs(d) <= 2) for (int b = 0; b < 5; b++) assertTrue(s.at(c.x() + a, c.y() + b, c.z() + d) != Kind.FLOW, "running lava " + a + " " + b + " " + d + " from the goal of " + o);
        });
        assertEquals(0, s.inLava);
    }

    /** Pools with lava falling into them are left alone: in the last five a clumsy client got into it, the falls 8 to 17 cells from where it was to stand. */
    @Test void lavaFallsRefused() {
        for (int seed : new int[] {0, 1, 2, 3, 151, 190, 881, 1488, 2533}) {
            Sim s = make(Pool.FALLS, seed);
            Site site = ObsidianMaker.look(s, open(s));
            assertTrue(!site.usable() && site.why().contains("lava falls"), "pool " + seed + ": " + site);
        }
        for (Pool kind : new Pool[] {Pool.LAKE, Pool.CAVE, Pool.CAVE_SEA, Pool.UNEVEN}) {
            Sim s = make(kind, 1);
            assertTrue(ObsidianMaker.look(s, open(s)).usable(), "" + kind);
        }
    }

    /** To and fro between a place to dig from and one to open a pit from, each no good when it got there. */
    @Test void notToAndFro() {
        for (int seed : new int[] {369, 780}) {
            Sim s = make(Pool.FALLS, seed);
            Op end = play(s, new ObsidianMaker(open(s)), 400, o -> { });
            assertTrue(!end.why().contains("did not end"), seed + ": " + end);
        }
    }

    /** A pool four below its bank: the water poured there runs down, then steps. */
    @Test void poolFarBelowItsBank() {
        Sim s = make(Pool.CAVE, 127);
        Site site = ObsidianMaker.look(s, open(s));
        assertTrue(site.usable() && site.sources() >= 10, "" + site);
        Op end = play(s, new ObsidianMaker(open(s)), 500, o -> { });
        assertEquals(Do.DONE, end.what(), "" + end);
        assertTrue(s.got >= 10 && s.inLava == 0);
    }

    /** Lava at the bottom of shafts one wide, two below the ground: to be seen and dug, but nobody gets down there and back for the drop. */
    @Test void poolNobodyGetsInto() {
        Sim s = flat();
        for (int a = 14; a < 22; a += 2) { s.put(a, G, 10, AIR); s.put(a, G - 1, 10, LAVA | SOURCE | 8); }
        Site site = ObsidianMaker.look(s, open(s));
        Op end = play(s, new ObsidianMaker(open(s)), 300, o -> { });
        assertEquals(0, s.got, "" + end);
        assertTrue(!site.usable() && site.sources() == 0, "" + site);
    }

    /** Past plants and other blocks' edges the bucket's look ends where it is meant to. */
    @Test void poursWhereMeant() {
        for (int seed : new int[] {29, 129, 149, 261}) {
            Sim s = make(Pool.DEEP, seed);
            play(s, new ObsidianMaker(open(s)), 300, o -> { });
            assertEquals(0, s.missed, "pours that went elsewhere, pool " + seed);
        }
    }

    /** One bad moment with every walk failing: with a single tunnel to the pool that is no reason to give it up. */
    @Test void walksThatFailForAWhile() {
        Sim s = square();
        for (int a = 1; a < Sim.NX - 1; a++) for (int c = 1; c < Sim.NZ - 1; c++) for (int b = G + 1; b < G + 6; b++) s.m[Sim.i(a, b, c)] = (byte) (a >= 14 && a < 18 && c >= 9 && c < 13 && b < G + 4 || a >= 4 && a < 14 && c == 10 && b < G + 3 ? AIR : STONE);
        s.x = 5.5;
        ObsidianMaker b = new ObsidianMaker(open(s));
        int[] bad = {12};
        Op end = null;
        for (int k = 0; k < 400 && (end == null || end.what() != Do.DONE && end.what() != Do.STUCK); k++) {
            end = b.next(s, s.x, s.y, s.z, 10 - s.got, s.full, false);
            if (end.what() == Do.WALK && bad[0]-- > 0 || end.what() != Do.DONE && end.what() != Do.STUCK && !s.client(end)) b.failed(end);
        }
        assertEquals(Do.DONE, end.what(), "got " + s.got + ", " + end);
    }

    /** A ledge between a wall and a stream of lava: along the ledge, not through the stream to the nearer side. */
    @Test void awayFromLavaDry() {
        Sim s = flat();
        for (int a = 5; a < 40; a++) for (int b = G + 1; b < G + 5; b++) s.m[Sim.i(a, b, 19)] = STONE;
        for (int a = 14; a <= 26; a++) s.m[Sim.i(a, G + 1, 21)] = (byte) (LAVA | 4);
        Op o = new ObsidianMaker(List.of()).next(s, 20.5, G + 1, 20.5, 10, true, false);
        assertEquals(CellBuilder.AWAY, o.why());
        assertEquals(20, o.cell().z(), "" + o);
        // in it already: the nearest way out
        s.m[Sim.i(20, G + 1, 20)] = (byte) (LAVA | 2);
        o = new ObsidianMaker(List.of()).next(s, 20.5, G + 1, 20.5, 10, true, false);
        assertEquals(new Cell(20, G + 1, 21), o.cell());
    }

    @Test void refillThatFails() {
        Sim s = square();
        ObsidianMaker b = new ObsidianMaker(open(s));
        int n = 0;
        Op o;
        while ((o = b.next(s, s.x, s.y, s.z, 10, false, true)).what() == Do.REFILL && n < 50) { b.failed(o); n++; }
        assertEquals(3, n);
        assertEquals(Do.STUCK, o.what());
    }

    /** The bucket's source gone from the pit, something else in its place. */
    static Op lose(Sim s, int block) {
        boolean[] gone = {false};
        return play(s, new ObsidianMaker(open(s)), 500, o -> {
            if (gone[0] || s.full || s.got + s.items.size() < 4) return;
            for (int k = 0; k < s.m.length; k++) if (Sim.source(s.m[k] & 0xff) && Sim.fluid(s.m[k] & 0xff) == WATER) { s.put(k / Sim.NY / Sim.NZ, k % Sim.NY, k / Sim.NY % Sim.NZ, block); gone[0] = true; }
        });
    }

    /** The water is lost for good (lava ran onto its source): what lies in the pit is still picked up, when the rest of the water has run off. */
    @Test void dropsWithoutWater() {
        Sim s = square();
        for (int a = 14; a < 18; a++) for (int c = 9; c < 13; c++) s.put(a, G, c, OBSIDIAN);
        List<Cell> cells = List.of(new Cell(14, G, 11), new Cell(15, G, 11), new Cell(16, G, 11));
        s.put(14, G, 11, WATER | SOURCE | 8);
        s.put(15, G, 11, AIR);
        s.put(16, G, 11, AIR);
        s.run(20, true);
        s.full = false;
        Item t = new Item();
        t.x = 16.5; t.y = G + 0.1; t.z = 11.5;
        s.items.add(t);
        s.put(14, G, 11, COBBLE);
        Op end = play(s, new ObsidianMaker(cells), 100, o -> { });
        assertEquals(1, s.got, "" + end);
        assertTrue(end.why().contains("no water"), "" + end);
    }

    @Test void waterThatFreezes() {
        Sim s = make(Pool.STEEP, 3);
        Op end = lose(s, ICE);
        assertEquals(Do.DONE, end.what(), "" + end);
        assertTrue(s.got >= 10 && s.full);
    }

    @Test void poolsLookedAt() {
        Sim s = flat();
        for (int a = 14; a < 18; a++) for (int c = 9; c < 13; c++) s.put(a, G, c, LAVA | SOURCE | 8);
        Site site = ObsidianMaker.look(s, open(s));
        assertTrue(site.usable() && site.sources() == 16, "" + site);
        assertTrue(ObsidianMaker.safe(s, site.stand()));
        // the same with a lid on, and as a hole in a wall with nowhere to stand
        for (int a = 14; a < 18; a++) for (int c = 9; c < 13; c++) s.put(a, G + 1, c, STONE);
        site = ObsidianMaker.look(s, List.of(new Cell(14, G, 9), new Cell(15, G, 10)));
        assertTrue(!site.usable() && site.why().contains("no open lava"), "" + site);
        s = flat();
        s.put(30, 5, 30, LAVA | SOURCE | 8);
        s.put(30, 6, 30, AIR);
        site = ObsidianMaker.look(s, List.of(new Cell(30, 5, 30)));
        assertTrue(!site.usable() && site.why().startsWith("no "), "" + site);
    }

    public static void main(String[] a) {
        StringBuilder log = new StringBuilder();
        System.out.println(run(Pool.valueOf(a[0]), Long.parseLong(a[1]), 10, a.length > 2, log, new int[20]));
        System.out.println(log);
    }
}
