package mcb.gather;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/** A round's plan with storage: the goal less what the supply containers hold, planned with what storage offers. */
public final class StockPlan {
    private StockPlan() { }

    /** The goal less what supply containers already hold of it (the build fetches that), and what storage offers. */
    public record Split(Map<String, Integer> goal, Map<String, Integer> stored) { }

    /** {@code supplyHas}: what the supply containers hold; {@code stored}: what all containers hold (the supply ones included). */
    public static Split split(Map<String, Integer> goal, Map<String, Integer> supplyHas, Map<String, Integer> stored) {
        Map<String, Integer> all = new HashMap<>(stored);
        Map<String, Integer> g = new LinkedHashMap<>();
        for (var e : goal.entrySet()) {
            int covered = Math.min(e.getValue(), supplyHas.getOrDefault(e.getKey(), 0));
            if (e.getValue() - covered > 0) g.put(e.getKey(), e.getValue() - covered);
            if (covered > 0) all.merge(e.getKey(), -covered, Integer::sum);
        }
        all.values().removeIf(v -> v <= 0);
        return new Split(g, all);
    }

    /**
     * The round's plan: for the chests of the build site while {@code depotGoal} is set, else for the build's goal.
     * {@code supplyHas} and {@code stored} are null without storage.
     */
    public static Plan plan(Planner planner, Map<String, Integer> depotGoal, Supplier<Map<String, Integer>> buildGoal, Map<String, Integer> have,
                            Map<String, Integer> supplyHas, Map<String, Integer> stored, Set<String> near, Set<String> seen) {
        Map<String, Integer> g = depotGoal != null ? depotGoal : buildGoal.get();
        if (stored == null) return planner.plan(g, have, near, seen);
        // (the build fetches its blocks from the supply containers, but not this run's chests: those it has to carry)
        Split sp = split(g, depotGoal != null ? Map.of() : supplyHas, stored);
        return planner.plan(sp.goal(), have, sp.stored(), near, seen);
    }
}
