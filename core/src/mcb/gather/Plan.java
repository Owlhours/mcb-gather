package mcb.gather;

import java.util.List;
import java.util.Map;

/**
 * A plan from what is carried now: the steps in order (the executor does the first and plans again), the goal's items
 * v1 can't get (item -> reason), what the goal is short of after what is carried (item -> count, the "cannot" items
 * included), and what the plan takes out of storage (item -> count; also the plan's first steps, as {@link Step.Take}).
 */
public record Plan(List<Step> steps, Map<String, String> cannot, Map<String, Integer> missing, Map<String, Integer> take) {
    public Plan(List<Step> steps, Map<String, String> cannot, Map<String, Integer> missing) {
        this(steps, cannot, missing, Map.of());
    }

    /** The steps after the takes from storage. */
    public List<Step> afterTakes() {
        int i = 0;
        while (i < steps.size() && steps.get(i) instanceof Step.Take) i++;
        return steps.subList(i, steps.size());
    }

    /** Nothing to do: the goal is carried (apart from what can't be got). */
    public boolean done() { return steps.isEmpty(); }

    public Step first() { return steps.isEmpty() ? null : steps.get(0); }
}
