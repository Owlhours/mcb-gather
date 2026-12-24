package mcb.gather;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * How many blaze rods a goal is short of. No plan gets rods yet (a blaze has to be fought for them), so what is made with them (copper
 * bulbs, brewing stands) can't be got; this says how many rods it is about, item by item, and why there are none.
 */
public final class BlazeRods {
    private BlazeRods() { }

    public static final String ROD = "blaze_rod";
    /** Two blazes a rod (it drops one in two times); a guess at a fight in the planner's units, it decides nothing yet. */
    private static final double COST = 60;

    /** The same sources and the blaze: for the planner {@link #need} counts with. */
    public static Map<String, Source> with(Map<String, Source> sources) {
        Map<String, Source> out = new LinkedHashMap<>(sources);
        out.put(ROD, new Source(ROD, java.util.List.of("blaze"), java.util.List.of(), COST));
        return out;
    }

    /**
     * The goal's items that could be got if there were blaze rods to be had, and how many rods more than are there each takes. What is carried
     * and stored counts once: for what the plan can get, then for the others in the goal's order. {@code cannot}: what the plan without rods can't get.
     *
     * @param rods a planner made with {@link #with}
     */
    public static Map<String, Integer> need(Planner rods, Map<String, Integer> goal, Set<String> cannot, Map<String, Integer> have, Map<String, Integer> stored) {
        Map<String, Integer> out = new LinkedHashMap<>(), sofar = new LinkedHashMap<>();
        // (what the plan can get comes first: it uses up the rods that are there)
        for (var e : goal.entrySet()) if (!cannot.contains(e.getKey())) sofar.put(e.getKey(), e.getValue());
        if (sofar.size() == goal.size()) return out;
        int before = 0;
        for (var e : goal.entrySet()) {
            if (!cannot.contains(e.getKey())) continue;
            sofar.put(e.getKey(), e.getValue());
            Plan p = rods.plan(sofar, have, stored, Set.of(Planner.TABLE, Planner.FURNACE), null);
            if (p.cannot().containsKey(e.getKey())) { sofar.remove(e.getKey()); continue; }   // (something else is missing too)
            int n = 0;
            for (Step s : p.steps()) if (s instanceof Step.Gather g && g.source().item().equals(ROD)) n += g.count();
            if (n > before) out.put(e.getKey(), n - before);
            before = Math.max(before, n);
        }
        return out;
    }

    /** Why an item that takes {@code n} rods can't be got. */
    public static String why(int n, boolean peaceful) {
        String rods = "needs " + n + " blaze rod" + (n == 1 ? "" : "s");
        return peaceful ? rods + ", which can't be had at peaceful" : rods + ", and fighting blazes is not built yet";
    }
}
