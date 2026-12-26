package mcb.gather.recover;

import java.util.Map;
import java.util.Set;
import mcb.gather.Plan;
import mcb.gather.Planner;
import mcb.gather.Step;

/**
 * Notices a run whose steps all say "ok" and that gets no nearer to its goal: something uses up what the step made, and it is made again, for
 * ever. Asked once a round; the work left ({@link #left}) has to fall below its lowest so far at least once in
 * {@code rounds} rounds. It only reports: what to do about it is not decided here.
 */
public final class Progress {
    public static final int ROUNDS = 10;

    private final int rounds;
    private double best = Double.POSITIVE_INFINITY;
    private int since;

    public Progress() { this(ROUNDS); }

    public Progress(int rounds) { this.rounds = rounds; }

    /**
     * The work left, in the planner's units (one craft = 1): that of the plan from here with a table and a furnace at hand and everything in
     * sight. So walking away from a table, or the last oak going out of sight (the planner then counts it at four times), is no step back; what
     * is used up is.
     *
     * @param stored what storage offers; empty without storage
     */
    public static double left(Planner planner, Map<String, Integer> goal, Map<String, Integer> have, Map<String, Integer> stored) {
        return left(planner.plan(goal, have, stored, Set.of(Planner.TABLE, Planner.FURNACE), null));
    }

    public static double left(Plan plan) {
        double c = 0;
        for (Step s : plan.steps()) {
            c += switch (s) {
                case Step.Gather g -> g.count() * g.source().cost();
                case Step.Hunt h -> h.count() * 4;
                case Step.Strip sp -> sp.count();
                case Step.Craft x -> x.times();
                case Step.Smelt x -> x.times();
                case Step.Harden x -> x.times();
                case Step.Take t -> t.count() / 64.0;
                case Step.Fill f -> f.count();
                case Step.Obsidian o -> o.count();
                case Step.Trip t -> t.items().values().stream().mapToInt(Integer::intValue).sum();
            };
        }
        return c;
    }

    /** A round begins with this left to do ({@link #left}): true when that has not fallen for {@code rounds} rounds (and again after as many more). */
    public boolean round(double left) {
        if (left < best - 1e-6) { best = left; since = 0; return false; }
        return ++since % rounds == 0;
    }

    /** Rounds since the work left last fell. */
    public int since() { return since; }

    /** The goal changed (another build, items added): counted from here. */
    public void restart() { best = Double.POSITIVE_INFINITY; since = 0; }
}
