package mcb.bot;

import static mcb.build.SimplePalette.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.Map;
import mcb.build.SimplePalette;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Doors, fence gates and trapdoors on the own walker's way: the planner's step, and the follower's part with a small model of a player and a door. */
class WalkGateTest {
    @BeforeAll static void tables() { SimplePalette.install(); }

    /** Flat ground up to y = 0, a wall 4 high across x = 5 whose only opening is at z = 0 (cells y = 1, 2), and what the test puts in. */
    static class W implements WalkPlan.World {
        final Map<Long, Integer> put = new HashMap<>();
        int clicks; boolean locked;
        static long key(int x, int y, int z) { return ((long) x & 0xfffff) << 40 | ((long) y & 0xfffff) << 20 | (long) z & 0xfffff; }
        void set(int x, int y, int z, int s) { put.put(key(x, y, z), s); }
        public int get(int x, int y, int z) {
            Integer s = put.get(key(x, y, z));
            return s != null ? s : y <= 0 || x == 5 && y <= 4 ? STONE : AIR;
        }
        W door(int s) { set(5, 1, 0, s); set(5, 2, 0, s); return this; }
        W gate() { set(5, 1, 0, GATE_SHUT); set(5, 2, 0, AIR); return this; }
        void click(int x, int y, int z) {
            clicks++;
            int s = get(x, y, z), to = s == DOOR_SHUT ? DOOR_OPEN : s == DOOR_OPEN ? DOOR_SHUT : s == GATE_SHUT ? GATE_OPEN : s == GATE_OPEN ? GATE_SHUT : s == HATCH_SHUT ? HATCH_OPEN : s == HATCH_OPEN ? HATCH_SHUT : -1;
            assertTrue(to >= 0, "clicked something that is no door: " + mcb.build.StateInfo.name(s));
            if (locked) return;
            if (s == DOOR_SHUT || s == DOOR_OPEN) for (int yy = y - 1; yy <= y + 1; yy++) if (get(x, yy, z) == s) set(x, yy, z, to);
            set(x, y, z, to);
        }
        /** Whether a player with the feet at (x,1,z) overlaps something solid. */
        boolean hits(double x, double z) {
            for (int cx = (int) Math.floor(x - 0.3); cx <= (int) Math.floor(x + 0.3); cx++) for (int cz = (int) Math.floor(z - 0.3); cz <= (int) Math.floor(z + 0.3); cz++) for (int y = 1; y <= 2; y++) {
                int s = get(cx, y, cz);
                double a = 0, b = 1, c = 0, d = 1;
                if (s == AIR || s == GATE_OPEN) continue;
                if (s == DOOR_SHUT || s == IRON_DOOR_SHUT) b = 0.1875;
                if (s == DOOR_OPEN) d = 0.1875;
                if (s == GATE_SHUT) { a = 0.375; b = 0.625; }
                if (x + 0.3 > cx + a + 1e-7 && x - 0.3 < cx + b - 1e-7 && z + 0.3 > cz + c + 1e-7 && z - 0.3 < cz + d - 1e-7) return true;
            }
            return false;
        }
    }

    double x, z, vx, vz;
    boolean sneaked;
    final WalkGate gate = new WalkGate();

    void move(W w, double tx, double tz, double accel) {
        double n = Math.max(1e-9, Math.hypot(tx - x, tz - z));
        vx = vx * 0.546 + (tx - x) / n * accel; vz = vz * 0.546 + (tz - z) / n * accel;
        // (as the game: a body already in something is not held by it)
        if (w.hits(x + vx, z) && !w.hits(x, z)) vx = 0; else x += vx;
        if (w.hits(x, z + vz) && !w.hits(x, z)) vz = 0; else z += vz;
    }

    /** Follows the leg as OwnWalk does (gate = false: without the door step, as before). Ticks to the leg's end, -1 = 400 passed, -2 = shut. */
    int follow(W w, WalkPlan.Leg l, boolean withGate) {
        x = l.xyz[0] + 0.5; z = l.xyz[2] + 0.5;
        int k = 1;
        for (int t = 0; t < 400; t++) {
            gate.at(l, k);
            boolean sneak = sneaked; sneaked = false;
            double here = Math.hypot(vx, vz);
            WalkGate.Do c = gate.close(w, x, 1, z, true, sneak);
            if (c == WalkGate.Do.CLICK) w.click(gate.cx, gate.cy, gate.cz);
            if (c != null) { move(w, x, z, 0); continue; }
            if (k >= l.length) return t;
            int bx = l.xyz[3 * k], bz = l.xyz[3 * k + 2];
            double hd = Math.hypot(bx + 0.5 - x, bz + 0.5 - z);
            if (l.move[k] == Nav.GATE && withGate) {
                if (WalkGate.through(l, k, x, 1, z)) { k++; continue; }
                int ax = l.xyz[3 * k - 3], az = l.xyz[3 * k - 1];
                switch (gate.step(w, l, k, x, 1, z, true, false, sneak, here)) {
                    case STAND -> { sneaked = true; move(w, ax + 0.5, az + 0.5, 0.03); }
                    case GO -> { sneaked = hd < 0.5; move(w, bx + 0.5 + 0.1 * (bx - ax), bz + 0.5 + 0.1 * (bz - az), sneaked ? 0.03 : 0.098); }
                    case CLICK -> { assertTrue(x < bx, "clicked from before it"); w.click(gate.cx, gate.cy, gate.cz); move(w, x, z, 0); }
                    case WAIT -> move(w, x, z, 0);
                    case SHUT -> { gate.at(null, 0); return -2; }
                }
                continue;
            }
            if (hd < 0.6 && !(k == l.length - 1 && gate.behind())) { k++; continue; }
            move(w, bx + 0.5, bz + 0.5, 0.098);
        }
        return -1;
    }

    static WalkPlan.Leg leg(W w, int gx) {
        WalkPlan.Leg l = new WalkPlan(w).plan(0, 1, 0, gx, 1, 0, 0);
        assertNotNull(l);
        int gates = 0;
        for (int k = 1; k < l.length; k++) if (l.move[k] == Nav.GATE) gates++;
        assertEquals(1, gates, "the way leads through the door");
        return l;
    }

    @Test void aShutDoorIsOpenedPassedAndClosed() {
        W w = new W().door(DOOR_SHUT);
        WalkPlan.Leg l = leg(w, 9);
        assertEquals(-1, follow(w, l, false), "without the door step it stands before the door (else this test shows nothing)");
        assertEquals(0, w.clicks);
        int t = follow(w, l, true);
        assertTrue(t > 0 && t < 160, "ticks " + t);
        assertEquals(DOOR_SHUT, w.get(5, 1, 0)); assertEquals(DOOR_SHUT, w.get(5, 2, 0));
        assertEquals(2, w.clicks);
        assertTrue(x > 8.8);
        assertFalse(gate.busy());
    }

    @Test void aLegThatEndsInTheDoorwayClosesTheDoorToo() {
        W w = new W().door(DOOR_SHUT);
        assertTrue(follow(w, leg(w, 5), true) > 0);
        assertEquals(DOOR_SHUT, w.get(5, 1, 0));
        assertFalse(w.hits(x, z), "not around the bot");
    }

    /** The builder's search is as it was: to it a closed gate is a cell to step into, and no further. */
    @Test void onlyTheWalkerGoesOnFromAGate() {
        W w = new W().gate();
        Grid g = new Grid(0, 1, 0, 1, 1, 1, new char[1], -8, -4, -8, 24, 16, 12, 1, false);
        for (int y = -4; y < 8; y++) for (int z = -8; z < 8; z++) for (int x = -8; x < 16; x++) g.cur[((y + 4) * 16 + z + 8) * 24 + x + 8] = (char) w.get(x, y, z);
        Nav nav = new Nav(g, new it.unimi.dsi.fastutil.ints.IntOpenHashSet());
        assertFalse(nav.search(0, 1, 0, 9, 1, 0, 60000, null));
        nav.throughGates = true;
        assertTrue(nav.search(0, 1, 0, 9, 1, 0, 60000, null));
    }

    @Test void aGateIsClosedOnceTheBodyIsOutOfIt() {
        // (the leg ends right behind it: the last step waits for the gate)
        for (int gx : new int[] {6, 9}) {
            W w = new W().gate();
            assertTrue(follow(w, leg(w, gx), true) > 0);
            assertEquals(GATE_SHUT, w.get(5, 1, 0), "goal at " + gx);
            assertEquals(2, w.clicks);
            assertFalse(w.hits(x, z));
        }
    }

    @Test void aDoorThatStaysShutIsGivenUpAfterThreeClicks() {
        W w = new W().door(DOOR_SHUT);
        w.locked = true;
        assertEquals(-2, follow(w, leg(w, 9), true));
        assertEquals(WalkGate.TRIES, w.clicks);
        assertNull(gate.close(w, x, 1, z, true, false), "nothing was opened, nothing is closed");
        assertFalse(gate.busy());
    }

    @Test void aDoorSomebodyElseOpenedIsLeftOpen() {
        W w = new W().door(DOOR_SHUT);
        WalkPlan.Leg l = leg(w, 9);
        w.door(DOOR_OPEN);
        assertTrue(follow(w, l, true) > 0);
        assertEquals(0, w.clicks);
        assertEquals(DOOR_OPEN, w.get(5, 1, 0));
    }

    @Test void aWalkCalledOffAtTheOpenDoorClosesIt() {
        W w = new W().door(DOOR_SHUT);
        WalkPlan.Leg l = leg(w, 9);
        int k = 1; while (l.move[k] != Nav.GATE) k++;
        gate.at(l, k);
        assertEquals(WalkGate.Do.CLICK, gate.step(w, l, k, 4.5, 1, 0.5, true, false, false, 0));
        w.click(gate.cx, gate.cy, gate.cz);
        assertEquals(WalkGate.Do.GO, gate.step(w, l, k, 4.5, 1, 0.5, true, false, false, 0));
        assertNull(gate.close(w, 4.5, 1, 0.5, true, false), "not while the step is being made");
        gate.at(null, 0);
        assertEquals(WalkGate.Do.CLICK, gate.close(w, 4.5, 1, 0.5, true, false));
        w.click(gate.cx, gate.cy, gate.cz);
        assertNull(gate.close(w, 4.5, 1, 0.5, true, false));
        assertEquals(DOOR_SHUT, w.get(5, 1, 0));
        assertFalse(gate.busy());
    }

    @Test void anIronDoorIsNoWay() {
        assertNull(new WalkPlan((x, y, z) -> y <= 0 || y == 4 ? STONE : Math.max(Math.abs(x), Math.abs(z)) == 3 ? x == 3 && z == 0 && y <= 2 ? IRON_DOOR_SHUT : STONE : AIR).plan(0, 1, 0, 6, 1, 0, 0));
    }

    /** A closed hut round the start, a door in its east wall, and behind it a goal that also needs blocks (4 up a bare pillar) or a dug tunnel. */
    static int hut(int x, int y, int z) {
        if (y <= 0) return STONE;
        if (Math.max(Math.abs(x), Math.abs(z)) == 3 && y <= 4) return x == 3 && z == 0 && y <= 2 ? DOOR_SHUT : BEDROCK;
        return Math.max(Math.abs(x), Math.abs(z)) < 3 && y == 4 ? BEDROCK : AIR;
    }
    static boolean has(WalkPlan.Leg l, byte m) { for (int k = 1; k < l.length; k++) if (l.move[k] == m) return true; return false; }

    @Test void aDoorOnTheWayToAPillar() {
        WalkPlan p = new WalkPlan((x, y, z) -> x == 9 && z == 0 && y <= 4 ? BEDROCK : hut(x, y, z));
        p.blocks = 20; p.pillarRule = (x, y, z) -> x > 4;
        WalkPlan.Leg l = p.plan(0, 1, 0, 9, 5, 0, 0);
        assertNotNull(l);
        assertTrue(has(l, Nav.GATE) && has(l, Nav.PILLAR));
    }

    @Test void aDoorOnTheWayToATunnel() {
        WalkPlan p = new WalkPlan((x, y, z) -> Math.abs(x - 12) <= 3 && Math.abs(z) <= 3 && y >= 1 && y <= 4 && !(x == 12 && z == 0 && y <= 2) ? STONE : hut(x, y, z));
        p.mineRule = (x, y, z) -> x > 8 && y > 0 ? 20 : -1;
        WalkPlan.Leg l = p.plan(0, 1, 0, 12, 1, 0, 0);
        assertNotNull(l);
        assertTrue(has(l, Nav.GATE) && has(l, Nav.MINE));
    }

    /** Up a ladder through a trapdoor and off beside it; the trapdoor is opened from the rung under it and closed from the floor above. */
    @Test void aTrapdoorOverALadder() {
        W w = new W();
        for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) w.set(x, 4, z, STONE);
        for (int y = 1; y <= 3; y++) w.set(0, y, 0, LADDER_NORTH);
        w.set(0, 4, 0, HATCH_SHUT);
        WalkPlan.Leg l = new WalkPlan(w).plan(0, 1, 1, 2, 5, 0, 0);
        assertNotNull(l);
        int k = 1; while (k < l.length && !WalkGate.needed(w, l, k)) k++;
        assertTrue(k < l.length, "a step into the trapdoor's cell");
        assertEquals(Nav.LADDER, l.move[k]);
        gate.at(l, k);
        assertEquals(WalkGate.Do.CLICK, gate.step(w, l, k, 0.5, 3.1, 0.5, false, true, false, 0.1));
        w.click(gate.cx, gate.cy, gate.cz);
        assertEquals(HATCH_OPEN, w.get(0, 4, 0));
        assertFalse(WalkGate.needed(w, l, k), "open: an ordinary ladder step");
        assertNull(gate.close(w, 0.5, 3.0, 0.5, false, false), "not before it is through");
        gate.at(l, k + 1);
        assertNull(gate.close(w, 0.5, 4.0, 0.5, false, false));
        assertNull(gate.close(w, 0.5, 5.0, 0.5, false, false), "not while climbing off it");
        assertEquals(WalkGate.Do.CLICK, gate.close(w, 0.9, 5.0, 0.5, true, false));
        w.click(gate.cx, gate.cy, gate.cz);
        assertEquals(HATCH_SHUT, w.get(0, 4, 0));
        assertNull(gate.close(w, 0.9, 5.0, 0.5, true, false));
        assertFalse(gate.busy());
    }

    @Test void noCornerIsCutAcrossADoorLeaf() {
        // along x past a shut door that stands in the way's own cell (leaf on its west side is behind it), then round the corner
        WalkPlan.Leg l = WalkFollowTest.leg(0, 0, 0, 1, 1, 1, 2, 1);
        Nav.CellRule ground = (x, y, z) -> true, leaf = (x, y, z) -> x == 1 && z == 0;
        assertEquals(3, WalkFollow.aim(l, 1, ground), "(open ground: the corner is cut)");
        assertEquals(1, WalkFollow.aim(l, 1, ground, leaf));
        // straight along a leaf nothing is cut
        assertEquals(3, WalkFollow.aim(WalkFollowTest.leg(0, 0, 1, 0, 2, 0, 3, 0), 1, ground, leaf));
        // never on past a door step
        l = WalkFollowTest.leg(0, 0, 1, 0, 2, 0, 3, 0);
        l.move[2] = Nav.GATE;
        assertEquals(1, WalkFollow.aim(l, 1, ground, leaf));
        assertEquals(0, WalkFollow.passed(l, 1, 1, 0.9, 0.5), "and the cell before it is reached, not passed");
    }
}
