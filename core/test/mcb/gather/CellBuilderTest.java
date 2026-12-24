package mcb.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import mcb.gather.CellBuilder.Do;
import mcb.gather.CellBuilder.Kind;
import mcb.gather.PortalPlan.Cell;
import mcb.gather.PortalPlan.Stage;
import mcb.gather.PortalPlan.Want;
import org.junit.jupiter.api.Test;

/** The portal's cells, and the builder played out in made-up Nether caves (a dug cell beside a lava source fills with lava). */
class CellBuilderTest {
    static int freeWalks;
    static final class Sim implements CellBuilder.World {
        final Map<Cell, Kind> m = new HashMap<>();
        final Kind rest;
        double x, y, z;
        int placed, broken, walks, blind, fromNether;

        Sim(Kind rest) { this.rest = rest; }

        @Override public Kind at(int a, int b, int c) { return m.getOrDefault(new Cell(a, b, c), rest); }
        Kind at(Cell c) { return m.getOrDefault(c, rest); }
        void set(Cell c, Kind k) { m.put(c, k); }

        /** Lava as the Nether has it: it falls, and runs 7 cells over ground, a cell each half second; it goes the same way. */
        final Map<Cell, Integer> lv = new HashMap<>();
        int clock, inLava, longest, waits;

        /** Plays the builder until it is done or stuck; returns its last word. */
        CellBuilder.Op play(CellBuilder b, int max) {
            for (int i = 0; i < max; i++) {
                CellBuilder.Op op = b.next(this, x, y, z);
                int t = 6;
                switch (op.what()) {
                    case DONE, STUCK -> { return op; }
                    case WAIT -> { waits++; t = 10; }
                    case WALK -> { walks++; if (op.blind()) freeWalks++;
                        Cell u = op.cell().add(0, -1, 0); while (op.blind() && !at(u).full()) { set(u, Kind.WEAK); placed++; u = u.add(0, -1, 0); }
                        t = 3 + (int) (5 * (Math.abs(op.cell().x() + 0.5 - x) + Math.abs(op.cell().z() + 0.5 - z)));
                        arrive(op.cell()); }
                    case BREAK -> { t = 12; broken++; assertTrue(at(op.cell()) != Kind.PORTAL && at(op.cell()) != Kind.FIXED, "" + op); set(op.cell(), Kind.AIR); if (op.blind()) blind++; }
                    case PLACE -> { placed++; if (op.blind()) blind++; assertTrue(at(op.cell()).open(), "" + op); assertTrue(at(op.against()).full(), "" + op);
                        set(op.cell(), op.want() == Want.OBSIDIAN ? Kind.OBSIDIAN : op.want() == Want.BLAST ? Kind.STRONG : Kind.WEAK); }
                }
                run(t);
                // the floor went from under it
                while (!at(new Cell((int) Math.floor(x), (int) Math.floor(y) - 1, (int) Math.floor(z))).full()) { y--; assertTrue(y > -20, "fell after " + op); }
                inLava = at(new Cell((int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z))).lava() ? inLava + t : 0;
                longest = Math.max(longest, inLava);
            }
            return new CellBuilder.Op(Do.STUCK, null, null, null, false, "did not end in " + max);
        }

        /** How far past the edge it comes in at a walk's last cell when it stops there (the real walker does); negative: always to the middle. */
        double edge = -1;

        /** The end of a walk: from the cell before the last on the shortest way. A walk within the cell goes to its middle. */
        void arrive(Cell to) {
            Cell from = new Cell((int) Math.floor(x), (int) Math.floor(y + 0.01), (int) Math.floor(z));
            Map<Cell, Cell> back = new HashMap<>(Map.of(from, from));
            java.util.ArrayDeque<Cell> q = new java.util.ArrayDeque<>(List.of(from));
            while (!q.isEmpty() && !back.containsKey(to) && back.size() < 4000) {
                Cell c = q.poll();
                for (int[] d : new int[][] {{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) for (int dy : new int[] {0, 1, -1}) {
                    Cell n = c.add(d[0], dy, d[1]);
                    if (!back.containsKey(n) && CellBuilder.standable(this, n)) { back.put(n, c); q.add(n); }
                }
            }
            Cell b = back.get(to);
            x = to.x() + 0.5; y = to.y(); z = to.z() + 0.5;
            if (edge < 0 || b == null || b.equals(to)) return;
            x += (b.x() - to.x()) * (0.5 - edge);
            z += (b.z() - to.z()) * (0.5 - edge);
        }

        void run(int ticks) { for (clock += ticks; clock >= 10; clock -= 10) flow(); }

        private Kind own(Cell c) { Kind k = m.getOrDefault(c, rest); return k == Kind.FLOW ? Kind.AIR : k; }
        private boolean shut(Cell c) { Kind k = own(c); return k != Kind.AIR && k != Kind.LAVA && k != Kind.PLANT && k != Kind.FIRE; }

        void flow() {
            Map<Cell, Integer> n = new HashMap<>();
            java.util.Set<Cell> near = new java.util.HashSet<>(lv.keySet());
            for (var e : m.entrySet()) if (e.getValue() == Kind.LAVA) { n.put(e.getKey(), 8); near.add(e.getKey()); }
            for (Cell c : List.copyOf(near)) for (int[] d : new int[][] {{0, -1, 0}, {1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}}) near.add(c.add(d[0], d[1], d[2]));
            for (Cell c : near) {
                if (n.containsKey(c) || shut(c) || c.y() < 45) continue;
                if (old(c.add(0, 1, 0)) > 0) { n.put(c, 8); continue; }
                int best = 0;
                for (int[] d : new int[][] {{1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}}) {
                    Cell q = c.add(d[0], 0, d[2]);
                    if (own(q) == Kind.LAVA || shut(q.add(0, -1, 0))) best = Math.max(best, old(q) - 1);
                }
                if (best > 0) n.put(c, best);
            }
            for (Cell c : lv.keySet()) if (!n.containsKey(c) && m.get(c) == Kind.FLOW) m.put(c, Kind.AIR);
            for (Cell c : n.keySet()) if (own(c) != Kind.LAVA) m.put(c, Kind.FLOW);
            lv.clear();
            lv.putAll(n);
        }
        private int old(Cell c) { return own(c) == Kind.LAVA ? 8 : shut(c) ? 0 : lv.getOrDefault(c, 0); }
    }

    static void portal(Sim s, PortalPlan p) {
        for (Cell c : p.frameBox()) s.set(c, Kind.OBSIDIAN);
        for (Cell c : p.portalCells()) s.set(c, Kind.PORTAL);
    }

    @Test void axesMatch() {
        PortalPlan a = new PortalPlan(10, 70, 20, true), b = new PortalPlan(10, 70, 20, false);
        assertEquals(new Cell(12, 73, 19), a.w(2, 3, -1));
        assertEquals(new Cell(9, 73, 22), b.w(2, 3, -1));
        assertEquals(6, a.portalCells().size());
        assertEquals(20, a.frameBox().size());
    }

    @Test void frameOnFlatGroundTakesTenObsidian() {
        for (boolean ax : new boolean[] {true, false}) {
            Sim s = new Sim(Kind.AIR);
            for (int x = -12; x <= 16; x++) for (int z = -12; z <= 16; z++) for (int y = -4; y <= 0; y++) s.set(new Cell(x, y, z), Kind.WEAK);
            s.x = -4.5; s.y = 1; s.z = -4.5;
            PortalPlan p = new PortalPlan(0, 0, 0, ax);
            CellBuilder.Op end = s.play(new CellBuilder(p.frameStages(), Set.of(), Set.of(), null, 1), 400);
            assertEquals(Do.DONE, end.what(), "" + end);
            int obs = 0;
            for (Cell c : p.frameBox()) if (s.at(c) == Kind.OBSIDIAN) obs++;
            assertEquals(10, obs);
            for (Cell c : p.portalCells()) assertEquals(Kind.AIR, s.at(c));
            assertTrue(s.blind <= 3, "hidden " + s.blind);   // the top corners go on a face above the eye
            assertTrue(s.placed <= 13, "placed " + s.placed);
        }
    }

    /** A cave round a portal: rock with air pockets, some open ground, lava sources; the portal's own air is dug as the game does. */
    static Sim cave(long seed, PortalPlan p, double air, int lava) {
        Random r = new Random(seed);
        Sim s = new Sim(Kind.WEAK);
        for (int i = 0; i < air * 60; i++) {
            Cell c = p.w(r.nextInt(16) - 6, r.nextInt(9), r.nextInt(16) - 8);
            int q = 1 + r.nextInt(3);
            for (int x = -q; x <= q; x++) for (int y = 0; y <= q; y++) for (int z = -q; z <= q; z++) if (x * x + y * y + z * z <= q * q) s.set(c.add(x, y, z), Kind.AIR);
        }
        // PortalForcer: air 3 deep and 4 wide over solid ground
        for (int z = -1; z <= 1; z++) for (int x = 0; x <= 3; x++) { s.set(p.w(x, 0, z), Kind.WEAK); for (int y = 1; y <= 4; y++) s.set(p.w(x, y, z), Kind.AIR); }
        portal(s, p);
        // springs as the game makes them: in rock, with at most one or two open sides; and a pool in the floor
        for (int i = 0, tries = 0; i < lava && tries < 4000; tries++) {
            Cell c = p.w(r.nextInt(16) - 6, r.nextInt(13) - 4, r.nextInt(16) - 8);
            int rock = 0;
            for (int[] d : new int[][] {{0, 1, 0}, {0, -1, 0}, {1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}}) if (s.at(c.add(d[0], d[1], d[2])).full()) rock++;
            if (s.at(c) == Kind.WEAK && rock >= 4 && s.at(c.add(0, 1, 0)) != Kind.PORTAL) { s.set(c, Kind.LAVA); i++; }
        }
        if (lava > 0 && seed % 3 == 0) for (int x = 0; x < 4; x++) for (int z = 0; z < 3; z++) for (int y = -1; y <= 0; y++) {
            Cell c = p.w(x + r.nextInt(2) * 5 - 3, y, z + 2);
            if (s.at(c) == Kind.WEAK && s.at(c.add(0, -1, 0)).full()) s.set(c, Kind.LAVA);
        }
        // the Nether's floor: fires, fungi, and things that are no full block
        for (int i = 0; i < seed % 4 * 6; i++) {
            Cell c = p.w(r.nextInt(16) - 6, r.nextInt(7), r.nextInt(16) - 8);
            if (s.at(c) == Kind.AIR && s.at(c.add(0, -1, 0)).full() && !p.portalCells().contains(c)) s.set(c, new Kind[] {Kind.FIRE, Kind.PLANT, Kind.OTHER}[i % 3]);
        }
        Cell in = p.w(1, 1, 0);
        s.x = in.x() + 0.5; s.y = in.y(); s.z = in.z() + 0.5;
        return s;
    }

    static void checkShell(Sim s, PortalPlan p, int px, int side, String what) {
        List<Stage> st = p.shellStages(px, side, true);
        for (var e : PortalPlan.last(st.subList(1, st.size())).entrySet()) assertTrue(CellBuilder.ok(e.getValue(), s.at(e.getKey())), what + ": " + e.getKey() + " is " + s.at(e.getKey()) + ", wanted " + e.getValue());
        for (Cell c : p.portalCells()) assertEquals(Kind.PORTAL, s.at(c), what);
        CellBuilder rule = new CellBuilder(st, Set.of(), Set.of(), null, 61);
        for (Cell c : p.lavaNear()) assertTrue(!s.at(c).lava() || !rule.loose(s, c), what + ": lava left at " + c);
        // the bot is outside the closed shell
        for (Cell c : p.tunnelCells(px, side)) assertTrue(!(Math.floor(s.x) == c.x() && Math.floor(s.z) == c.z() && Math.abs(s.y - c.y()) < 2), what + ": shut in at " + c);
    }

    /** The way home: the plug out again from the landing, two blocks broken and nothing else, and a way in to the portal. */
    static void opensAgain(Sim s, PortalPlan p, int px, int side, String what) {
        List<Cell> t = p.tunnelCells(px, side);
        Map<Cell, Want> m = new java.util.LinkedHashMap<>();
        m.put(t.get(3).add(0, 1, 0), Want.AIR);
        m.put(t.get(3), Want.AIR);
        int broken = s.broken, placed = s.placed;
        CellBuilder.Op end = s.play(new CellBuilder(List.of(new Stage("opening", m, Set.of(p.landing(px, side)))), Set.of(), Set.of(), null, 61), 60);
        assertEquals(Do.DONE, end.what(), what + ": " + end);
        assertEquals(2, s.broken - broken, what);
        assertEquals(placed, s.placed, what);
        for (Cell c : t) assertTrue(CellBuilder.standable(s, c), what + ": no way through " + c);
    }

    /**
     * The real walker stops as soon as it is in the cell, at its edge: from inside the tunnel to the place outside its mouth, that leaves the
     * body in the mouth, where the plug goes. (4 of 5 test runs ended there.)
     */
    @Test void plugFromTheEdgeOfTheLanding() {
        for (double edge : new double[] {0.02, 0.1, 0.25}) {
            int done = 0, plug = 0;
            StringBuilder bad = new StringBuilder();
            for (int seed = 0; seed < 100; seed++) {
                PortalPlan p = new PortalPlan(3, 60, -5, seed % 2 == 0);
                Sim s = cave(seed, p, (seed % 5) / 2.0, 0);
                s.edge = edge;
                int px = 1 + seed % 2, side = seed % 4 < 2 ? -1 : 1;
                List<Stage> st = p.shellStages(px, side, true);
                CellBuilder.Op end = s.play(new CellBuilder(st, p.lavaZone(st), p.lavaNear(), p.stairs(side), 61), 3000);
                if (end.what() == Do.DONE) {
                    checkShell(s, p, px, side, "seed " + seed);
                    done++;
                    opensAgain(s, p, px, side, "seed " + seed);
                    continue;
                }
                Set<Cell> mouth = st.get(st.size() - 1).wants().keySet();
                List<Cell> open = new CellBuilder(st, p.lavaZone(st), p.lavaNear(), null, 61).open(s);
                if (open.size() == 2 && mouth.containsAll(open)) plug++;
                bad.append("\n  seed ").append(seed).append(": ").append(end);
            }
            System.out.println("edge " + edge + ": done " + done + " of 100, only the plug missing " + plug);
            assertEquals(100, done, "edge " + edge + ", only the plug missing in " + plug + bad);
        }
    }

    @Test void shellInCaves() {
        int done = 0, all = 0, maxPlaced = 0, blind = 0, wet = 0, hard = 0, worst = 0, worstOf = 0;
        StringBuilder bad = new StringBuilder();
        for (int seed = 0; seed < 300; seed++) for (int lava : new int[] {0, 3, 12}) {
            PortalPlan p = new PortalPlan(3, 60, -5, seed % 2 == 0);
            Sim s = cave(seed, p, (seed % 5) / 2.0, lava);
            int px = 1 + seed % 2, side = seed % 4 < 2 ? -1 : 1;
            List<Stage> st = p.shellStages(px, side, true);
            CellBuilder.Op end;
            s.run(600);
            try { end = s.play(new CellBuilder(st, p.lavaZone(st), p.lavaNear(), p.stairs(side), 61), 3000); }
            catch (AssertionError e) { end = new CellBuilder.Op(Do.STUCK, null, null, null, false, "" + e.getMessage()); }
            if (s.longest > 0) wet++;
            if (s.longest > worst) { worst = s.longest; worstOf = seed * 100 + lava; }
            if (end.what() == Do.DONE) { checkShell(s, p, px, side, "seed " + seed + " lava " + lava); maxPlaced = Math.max(maxPlaced, s.placed); blind += s.blind; }
            // 3 sources round the portal is about what the game makes at most (24 tries a chunk, all heights). 12 is far
            // more than that: some of those are given up, with lava coming from out of reach, but none may go round in circles
            if (lava == 12) { if (end.what() == Do.DONE) hard++; else if (end.why().startsWith("did not end")) bad.append("\n  seed ").append(seed).append(" lava 12 ").append(end); }
            else { all++; if (end.what() == Do.DONE) done++; else bad.append("\n  seed ").append(seed).append(" lava ").append(lava).append(": ").append(end).append(" (placed ").append(s.placed).append(')'); }
        }
        System.out.println("free walks " + freeWalks + ", bot in lava in " + wet + " runs, longest " + worst + " ticks (seed " + worstOf + ")");
        System.out.println("shells done " + done + "/" + all + " and " + hard + "/300 among 12 sources, most blocks placed " + maxPlaced + ", hidden operations " + blind + bad);
        assertTrue(hard >= 285, "among 12 sources: " + hard);
        assertTrue(done >= 596, bad.toString());   // (two known: cut off by a lava fall whose source it can't get at; it says so and stops)
        assertTrue(!bad.toString().contains("did not end"), bad.toString());
    }
}
