package mcb.gather.recover;

import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Deque;
import java.util.Set;
import mcb.gather.Plan;
import mcb.gather.Step;

/**
 * Notices a run that gets nearer, but in needlessly small steps: again and again a little of an item, while the same plan needs much more of it
 * later (8 cobblestone for a furnace, 200 rounds long, with 500 for the build further down: what comes in counts for the build, and the furnace's 8
 * are missing again; or 60 furnaces made one at a time). {@link Progress} does not see that, since less is left every round. It only reports.
 */
public final class SmallSteps {
    /** Such a step in at least {@link #OFTEN} of the last {@link #WINDOW} rounds; the plan needs {@link #MORE} times as much of the item later. */
    static final int WINDOW = 20, OFTEN = 10, MORE = 4;

    private final Deque<String> last = new ArrayDeque<>();

    /** The round's plan: the item that comes in small steps when it is time to say so (once, and again after as many rounds more), else null. */
    public String round(Plan plan) {
        String item = small(plan);
        last.addLast(item == null ? "" : item);
        if (last.size() > WINDOW) last.removeFirst();
        if (item == null || Collections.frequency(last, item) < OFTEN) return null;
        last.clear();
        return item;
    }

    /** The item of the plan's first step when the plan needs much more of it later, else null. */
    static String small(Plan plan) {
        if (plan.afterTakes().isEmpty() || plan.afterTakes().size() != plan.steps().size()) return null;   // (taking out of storage is one trip for all)
        Step first = plan.first();
        Set<String> of = Failure.items(first);
        int later = 0;
        for (Step s : plan.steps()) if (s != first && s.getClass() == first.getClass() && !Collections.disjoint(of, Failure.items(s))) later += amount(s);
        return later >= MORE * amount(first) ? Failure.name(of) : null;
    }

    private static int amount(Step s) {
        return switch (s) {
            case Step.Gather g -> g.count();
            case Step.Hunt h -> h.count();
            case Step.Strip sp -> sp.count();
            case Step.Craft c -> c.times();
            case Step.Smelt m -> m.times();
            case Step.Harden h -> h.times();
            case Step.Take t -> t.count();
            case Step.Fill f -> f.count();
            case Step.Obsidian o -> o.count();
            case Step.Trip t -> 1;
        };
    }
}
