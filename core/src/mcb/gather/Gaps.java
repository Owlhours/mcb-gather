package mcb.gather;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * What of a goal can't be had, in numbers: a plan only says which items it can't get all of. Of each such item as many
 * stay in the goal as can be had (4 of 20 quartz stairs from the quartz in the chest); the rest is the gap.
 */
public final class Gaps {
    private Gaps() { }

    /** The goal without its gaps, the gaps (item -> how many, never 0) and why, in the goal's order. */
    public record Fit(Map<String, Integer> goal, Map<String, Integer> gaps, Map<String, String> why) { }

    /**
     * @param plan the plan for a goal, everything else (what is carried, stored and near) as it is now
     * @param mayLack whether the build can do without some of the item: not its temporary blocks. Such an item stays in the
     *     goal in full, and the plan for {@link Fit#goal} still can't get it
     */
    public static Fit fit(Map<String, Integer> goal, Function<Map<String, Integer>, Plan> plan, Predicate<String> mayLack) {
        Map<String, Integer> g = new LinkedHashMap<>(goal), gaps = new LinkedHashMap<>();
        Map<String, String> why = new LinkedHashMap<>();
        // (a round may show another: two items share the last iron, and the first one keeps it)
        for (int round = 0; round <= goal.size(); round++) {
            Map<String, String> cannot = plan.apply(g).cannot();
            List<String> lack = new ArrayList<>();
            for (String k : g.keySet()) if (cannot.containsKey(k) && mayLack.test(k)) lack.add(k);
            if (lack.isEmpty()) break;
            // all of them out first, then back in one by one, each as many as go beside those already in
            Map<String, Integer> full = new LinkedHashMap<>(g);
            for (String k : lack) g.put(k, 0);
            for (String k : lack) {
                int have = 0, no = full.get(k);
                g.put(k, no);
                if (!plan.apply(g).cannot().containsKey(k)) continue;   // (it was only the others' share of the same material)
                while (no - have > 1) {
                    int n = (have + no) >>> 1;
                    g.put(k, n);
                    if (plan.apply(g).cannot().containsKey(k)) no = n; else have = n;
                }
                g.put(k, have);
                gaps.merge(k, full.get(k) - have, Integer::sum);
                why.putIfAbsent(k, cannot.get(k));
            }
            g.values().removeIf(n -> n == 0);
        }
        return new Fit(g, inOrder(goal, gaps), inOrder(goal, why));
    }

    private static <V> Map<String, V> inOrder(Map<String, Integer> goal, Map<String, V> m) {
        Map<String, V> out = new LinkedHashMap<>();
        for (String k : goal.keySet()) if (m.containsKey(k)) out.put(k, m.get(k));
        return out;
    }
}
