package mcb.gather;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Baritone's list of scaffolding kinds over a gather run, without the game: what a round allows, when the list is set
 * again, and the walk home's own lists. The client's GatherRun hands what this returns to Baritone.
 * Kinds are item ids without the namespace.
 */
public final class Scaffolding {
    /** Blocks Baritone may use as scaffolding, if the run does not need them. */
    public static final String[] KINDS = {"dirt", "cobblestone", "netherrack", "stone", "andesite", "diorite", "granite", "tuff", "cobbled_deepslate", "sandstone", "coarse_dirt"};

    /** The kinds this round allows, each with the count it must not go under (its goal count, or 0). */
    private Map<String, Integer> floor = Map.of();
    private int ticks;
    /** The walk home set its own list: left as it is until the next {@link #round}. */
    private boolean held;
    /** The round's list Baritone was last given (space separated); null: give it again. */
    private String last;

    /**
     * A new round: kinds in the goal or used by a planned step stay off the list unless carried well beyond the goal.
     * Ask {@link #due} right after.
     */
    public void round(Map<String, Integer> have, Map<String, Integer> goal, Set<String> used) {
        Map<String, Integer> f = new LinkedHashMap<>();
        for (String k : KINDS) {
            int n = have.getOrDefault(k, 0);
            if (n == 0) continue;
            if (used.contains(k) || used.contains("minecraft:" + k)) continue;
            if (n <= goal.getOrDefault(k, 0) + 8 && goal.containsKey(k)) continue;
            f.put(k, goal.getOrDefault(k, 0));
        }
        floor = f;
        if (held) last = null;   // (Baritone holds the walk home's list: set ours again)
        held = false;
    }

    /**
     * Asked every tick: the list to give Baritone now, or null to leave it as it is. Looked at every 10 ticks (at once
     * while there is none to leave): a kind is off the list while it is down to its floor. Call {@link #given} once
     * Baritone has it.
     */
    public List<String> due(Supplier<Map<String, Integer>> carried) {
        if (held || (floor.isEmpty() && "".equals(last))) return null;
        if (++ticks % 10 != 0 && last != null) return null;
        Map<String, Integer> have = carried.get();
        List<String> ok = new ArrayList<>();
        for (var e : floor.entrySet()) {
            if (have.getOrDefault(e.getKey(), 0) <= e.getValue()) continue;
            ok.add(e.getKey());
        }
        return String.join(" ", ok).equals(last) ? null : ok;
    }

    /** Baritone has another list now (the player's, after a pause): {@link #due} gives the round's again. */
    public void forget() { last = null; }

    public void given(List<String> kinds) {
        last = String.join(" ", kinds);
    }

    /**
     * The raised home's pillar: the carried ones of its kinds, whatever the round's floors say. The list is the
     * pillar's until the next round, also when it is empty.
     */
    public List<String> pillar(Collection<String> kinds, Map<String, Integer> have) {
        held = true;
        return carriedOf(kinds, have);
    }

    /**
     * A walk-back climb rule fired: the carried ones of these kinds. If there are any, the list is the climb's until the
     * next round; if there are none, nothing is to be set and the round's list stays.
     */
    public List<String> climb(Collection<String> kinds, Map<String, Integer> have) {
        List<String> ok = carriedOf(kinds, have);
        if (!ok.isEmpty()) held = true;
        return ok;
    }

    private static List<String> carriedOf(Collection<String> kinds, Map<String, Integer> have) {
        List<String> ok = new ArrayList<>();
        for (String k : kinds) if (have.getOrDefault(k, 0) > 0) ok.add(k);
        return ok;
    }
}
