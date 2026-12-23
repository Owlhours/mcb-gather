package mcb.gather;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** What a new plan means when a run thinks it has everything: on setting out for home, and on arriving there. */
public final class Arrival {
    private Arrival() { }

    /** Blocks Baritone may use as scaffolding, if the run does not need them. */
    public static final List<String> THROW = List.of("dirt", "cobblestone", "netherrack", "stone", "andesite", "diorite", "granite", "tuff", "cobbled_deepslate", "sandstone", "coarse_dirt");

    /** The run has all of its goal and goes home to build ({@code cannot}: what the run's first plan could not get). */
    public static boolean hasAll(Plan plan, Map<String, String> cannot) {
        return plan.done() && cannot.isEmpty();
    }

    /**
     * Short on arrival only of what was gathered on top for the way home (wherever the plan would get it from: the ground, a chest, a furnace),
     * a raised home's pillar included, each kind by itself: the build may start.
     */
    public static boolean withinSlack(WalkSlack slack, Plan again) {
        return slack.covers(gettable(again));
    }

    /** Short on arrival: what to add to the goal for the next way home ({@code took}: what this one put down, per kind). */
    public static Map<String, Integer> raise(WalkSlack slack, Plan again, Map<String, Integer> took) {
        return slack.raise(gettable(again), took);
    }

    /** What is missing without what can't be got: the caller has let that through (a supply container the run could not open holds it), so it is
     *  no reason to go and gather again (it never got less: gathered, walked home, short again, for ever). */
    private static Map<String, Integer> gettable(Plan again) {
        Map<String, Integer> m = new LinkedHashMap<>(again.missing());
        m.keySet().removeAll(again.cannot().keySet());
        return m;
    }
}
