package mcb.gather;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The cells of a nether portal and of what is built round it, in the portal's own axes: x 0..3 along the frame, y 0..4 up
 * (y 0 = the bottom obsidian, level with the floor, so one walks at y 1), z across it. Plain geometry, no game.
 * The same shape is judged after a probe run by the harness (shell_judge.py): keep the two in step.
 *
 * @param x0 world cell of the local origin (the frame's lower corner at the low end), with y0 and z0
 * @param alongX the frame runs along the world's x axis (else z)
 */
public record PortalPlan(int x0, int y0, int z0, boolean alongX) {
    public record Cell(int x, int y, int z) {
        public Cell add(int dx, int dy, int dz) { return new Cell(x + dx, y + dy, z + dz); }
        @Override public String toString() { return x + " " + y + " " + z; }
    }

    /** What a cell has to be: empty, any full block, a full block a fireball can't break, obsidian. */
    public enum Want { AIR, SOLID, BLAST, OBSIDIAN }

    /** Wants worked off one stage after the other; {@code from}: the only cells to stand in for it (empty = anywhere). */
    public record Stage(String name, Map<Cell, Want> wants, Set<Cell> from) {
        Stage(String name, Map<Cell, Want> wants) { this(name, wants, Set.of()); }
    }

    /** Local to world. */
    public Cell w(int x, int y, int z) {
        return alongX ? new Cell(x0 + x, y0 + y, z0 + z) : new Cell(x0 + z, y0 + y, z0 + x);
    }

    public Set<Cell> portalCells() {
        Set<Cell> s = new LinkedHashSet<>();
        for (int y = 1; y <= 3; y++) for (int x = 1; x <= 2; x++) s.add(w(x, y, 0));
        return s;
    }

    /** The 4x5 rectangle of the frame and the portal in it. */
    public Set<Cell> frameBox() {
        Set<Cell> s = new LinkedHashSet<>();
        for (int y = 0; y <= 4; y++) for (int x = 0; x <= 3; x++) s.add(w(x, y, 0));
        return s;
    }

    // ------------------------------------------------------------------------------------------------ the new portal

    /** Building the frame: 10 obsidian, any full block in the corners (they hold the first side and top block). */
    public List<Stage> frameStages() {
        Map<Cell, Want> ground = new LinkedHashMap<>(), frame = new LinkedHashMap<>();
        for (int z : new int[] {0, -1, 1, -2}) for (int x = 0; x <= 3; x++) if (z != 0 || x == 0 || x == 3) ground.put(w(x, 0, z), Want.SOLID);
        for (int z = -2; z <= 1; z++) for (int y = 4; y >= 1; y--) for (int x = 0; x <= 3; x++) if (z != 0 && y <= 3 || z == 0) ground.put(w(x, y, z), Want.AIR);
        for (int x = 1; x <= 2; x++) frame.put(w(x, 0, 0), Want.OBSIDIAN);
        for (int y = 1; y <= 3; y++) for (int x = 0; x <= 3; x += 3) frame.put(w(x, y, 0), Want.OBSIDIAN);
        for (int x = 0; x <= 3; x += 3) frame.put(w(x, 4, 0), Want.SOLID);
        for (int x = 1; x <= 2; x++) frame.put(w(x, 4, 0), Want.OBSIDIAN);
        return List.of(new Stage("ground", ground), new Stage("frame", frame));
    }

    // -------------------------------------------------------------------------------------------- the Nether-side shell

    /** The tunnel's feet cells (local), pocket first, mouth last: out from column px on one side, then one to the side. */
    static int[][] tunnel(int px, int side) {
        int bend = px == 1 ? -1 : 1;
        return new int[][] {{px, 1, side}, {px, 1, 2 * side}, {px, 1, 3 * side}, {px + bend, 1, 3 * side}};
    }

    /** The cells just outside the mouth: where one stands to close it. */
    public Cell landing(int px, int side) { return w(px == 1 ? -1 : 4, 1, 3 * side); }

    public List<Cell> tunnelCells(int px, int side) {
        List<Cell> l = new ArrayList<>();
        for (int[] t : tunnel(px, side)) l.add(w(t[0], t[1], t[2]));
        return l;
    }

    /**
     * The shell: a walkway round the frame to build from, then every cell touching the frame, then the walls of the tunnel,
     * then the plug in its mouth. A later stage may want something else of a cell than an earlier one (the walkway is where
     * the tunnel's walls go): the last one holds ({@link #last}).
     */
    public List<Stage> shellStages(int px, int side, boolean plug) {
        int[][] t = tunnel(px, side);
        Set<Cell> walk = new LinkedHashSet<>();
        for (int[] c : t) { walk.add(w(c[0], 1, c[2])); walk.add(w(c[0], 2, c[2])); }
        Cell land = landing(px, side);
        Map<Cell, Want> ring = new LinkedHashMap<>(), shell = new LinkedHashMap<>(), tun = new LinkedHashMap<>();
        for (int z = -2; z <= 2; z++) for (int x = -2; x <= 5; x++) if (Math.abs(z) == 2 || x == -2 || x == 5) stand(ring, w(x, 1, z));
        stand(ring, land);
        stand(ring, w(px == 1 ? -2 : 5, 1, 3 * side));
        Set<Cell> box = frameBox();
        for (int y = -1; y <= 5; y++) for (int z : new int[] {0, -side, side}) for (int x = -1; x <= 4; x++) {
            Cell c = w(x, y, z);
            // under the frame any full block will do: its own bottom row is obsidian, and digging there meets lava
            if (!box.contains(c)) shell.put(c, walk.contains(c) ? Want.AIR : y == -1 ? Want.SOLID : Want.BLAST);
        }
        for (Cell c : walk) tun.put(c, Want.AIR);
        for (int dy = -1; dy <= 2; dy++) for (int[] c : t) for (int[] d : new int[][] {{0, 0}, {1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
            boolean over = dy == -1 || dy == 2;       // floor and roof only straight over the walk, walls only beside it
            if (over != (d[0] == 0 && d[1] == 0)) continue;
            Cell q = w(c[0] + d[0], 1 + dy, c[2] + d[1]);
            if (walk.contains(q) || box.contains(q) || shell.containsKey(q) || q.x() == land.x() && q.z() == land.z()) continue;
            tun.put(q, Want.BLAST);
        }
        for (Cell q : List.copyOf(tun.keySet())) if (q.y() == y0 + 1 && !walk.contains(q) && !tun.containsKey(q.add(0, -1, 0)) && !shell.containsKey(q.add(0, -1, 0)))
            tun.put(q.add(0, -1, 0), Want.SOLID);   // the walls' footing: over a drop they have nothing to stand on
        List<Stage> out = new ArrayList<>(List.of(new Stage("walkway", ring), new Stage("shell", shell), new Stage("tunnel", tun)));
        if (plug) {
            Map<Cell, Want> pl = new LinkedHashMap<>();
            Cell m = w(t[3][0], 1, t[3][2]);
            pl.put(m, Want.BLAST);
            pl.put(m.add(0, 1, 0), Want.BLAST);
            out.add(new Stage("plug", pl, Set.of(land)));
        }
        return out;
    }

    /** Five steps up along the shell's back (the side away from the tunnel) onto its roof, for lava out of reach from the ground. */
    public Stage stairs(int side) {
        Map<Cell, Want> m = new LinkedHashMap<>();
        Set<Cell> from = new LinkedHashSet<>(Set.of(w(5, 1, -2 * side)));   // from its foot up, not from the side it closes off
        m.put(w(5, 3, -2 * side), Want.AIR);   // headroom to get onto the first
        for (int i = 0; i < 5; i++) {
            Cell step = w(4 - i, 1 + i, -2 * side);
            for (int h = 3; h >= 1; h--) m.put(step.add(0, h, 0), Want.AIR);
            m.put(step, Want.SOLID);
            from.add(step.add(0, 1, 0));
        }
        for (int x = 0; x <= 3; x++) for (int h = 7; h >= 6; h--) m.put(w(x, h, -side), Want.AIR);
        for (int x = 0; x <= 3; x++) from.add(w(x, 6, -side));
        return new Stage("stairs", m, from);
    }

    private static void stand(Map<Cell, Want> m, Cell feet) {
        m.put(feet.add(0, -1, 0), Want.SOLID);
        m.put(feet.add(0, 1, 0), Want.AIR);
        m.put(feet, Want.AIR);
    }

    /** What each cell has to be in the end. */
    public static Map<Cell, Want> last(List<Stage> stages) {
        Map<Cell, Want> m = new LinkedHashMap<>();
        for (Stage s : stages) m.putAll(s.wants());
        return m;
    }

    /** Where lava has to go: within 4 of the frame. */
    public Set<Cell> lavaNear() {
        Set<Cell> s = new LinkedHashSet<>();
        for (int y = 8; y >= -4; y--) for (int z = -4; z <= 4; z++) for (int x = -4; x <= 7; x++) {
            int dx = Math.max(Math.max(-x, x - 3), 0), dy = Math.max(Math.max(-y, y - 4), 0);
            if (dx * dx + dy * dy + z * z <= 16) s.add(w(x, y, z));
        }
        return s;
    }

    /** Where it goes if it can be reached: that, and 2 round everything built or walked, higher up over it (it runs down). */
    public Set<Cell> lavaZone(List<Stage> stages) {
        Set<Cell> s = lavaNear();
        for (Cell c : last(stages).keySet()) for (int dy = 4; dy >= -1; dy--) for (int dz = -2; dz <= 2; dz++) for (int dx = -2; dx <= 2; dx++) s.add(c.add(dx, dy, dz));
        return s;
    }
}
