package mcb.bot;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import mcb.build.StateInfo;

/**
 * (own walker) What the walker takes blocks for where the builder's tables say otherwise: lava and powder snow are hazards and no way
 * through (the builder's LAVAGUARD / SNOWGUARD are switches of the survival harness), vines are rungs. The tables are shared with the
 * builder that runs in the same client after the gather, so the marks are in them only while one of {@link WalkPlan}'s questions runs
 * ({@link #on} .. {@link #off}). Also the per-state facts of the route costs.
 */
final class WalkMarks {
    /** Lava or fire: what the gather's alarm (GatherRun.hazardNear) goes off at. */
    final boolean[] alarm = new boolean[StateInfo.N];
    /** Sweet berry bushes that hurt (from age 1 on). */
    final boolean[] thorns = new boolean[StateInfo.N];
    private int[] shut;
    private final IntArrayList rungs = new IntArrayList();
    private boolean[] wasHazard, wasWalk;
    private byte[] wasRung;
    private int depth;

    WalkMarks() {
        IntArrayList l = new IntArrayList();
        for (int i = 0; i < StateInfo.N; i++) {
            if (StateInfo.lava[i] || StateInfo.powder[i]) l.add(i);
            String b = StateInfo.blockName[i];
            alarm[i] = StateInfo.lava[i] || "fire".equals(b) || "soul_fire".equals(b);
            thorns[i] = "sweet_berry_bush".equals(b) && !StateInfo.name[i].contains("age=0");
        }
        shut = l.toIntArray();
    }

    /** State s (a vine ...) is climbed like a ladder. */
    void rung(int s) { rungs.add(s); }

    /** State s is a hazard and no way through. */
    void shut(int s) {
        shut = java.util.Arrays.copyOf(shut, shut.length + 1);
        shut[shut.length - 1] = s;
        wasHazard = null;
    }

    void on() {
        if (depth++ > 0) return;
        int n = shut.length, r = rungs.size();
        if (wasHazard == null) { wasHazard = new boolean[n]; wasWalk = new boolean[n]; }
        if (wasRung == null || wasRung.length != r) wasRung = new byte[r];
        for (int k = 0; k < n; k++) {
            int s = shut[k];
            wasHazard[k] = StateInfo.hazard[s]; wasWalk[k] = StateInfo.walkThrough[s];
            StateInfo.hazard[s] = true; StateInfo.walkThrough[s] = false;
        }
        for (int k = 0; k < r; k++) { int s = rungs.getInt(k); wasRung[k] = StateInfo.rung[s]; StateInfo.rung[s] = 1; }
    }

    void off() {
        if (--depth > 0) return;
        for (int k = 0; k < shut.length; k++) { StateInfo.hazard[shut[k]] = wasHazard[k]; StateInfo.walkThrough[shut[k]] = wasWalk[k]; }
        for (int k = 0; k < wasRung.length; k++) StateInfo.rung[rungs.getInt(k)] = wasRung[k];
    }
}
