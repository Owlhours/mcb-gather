package mcb.gather;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/** Which kind the build's 32 temporary blocks are now (dirt or cobblestone), and what a raised home adds to them. */
public final class TempBlocks {
    /** How many temporary blocks the goal holds. */
    static final int N = 32;

    /** The temporary-block kinds this build allows (dirt, cobblestone), the goal's own first. */
    public final List<String> kinds;
    /** The kind chosen last, null before the first choice. */
    String now;
    private boolean noMoreDirt;
    private final Consumer<String> note;

    public TempBlocks(List<String> kinds, Consumer<String> note) { this.kinds = kinds; this.note = note; }

    /**
     * The goal with its 32 temporary blocks of the kind that is cheapest now: the builder takes any kind the build does
     * not use (the one it has most of), so cobblestone already carried counts, and in a desert, or down a mine, the
     * temporary blocks are cobblestone rather than dirt that is not there. {@code below}: underground.
     */
    public Map<String, Integer> goal(Map<String, Integer> goal, Map<String, Integer> have, Set<String> seen, boolean below) {
        if (kinds.size() < 2 || !kinds.get(0).equals("dirt") || !goal.containsKey("dirt")) return goal;
        int dirt = have.getOrDefault("dirt", 0), cob = have.getOrDefault("cobblestone", 0);
        if (noMoreDirt) {   // all of it cobblestone, what is on top for the way home too; dirt already carried is used when it is enough for the build
            Map<String, Integer> g = new LinkedHashMap<>(goal);
            int cobble = g.remove("dirt");
            if (dirt >= N && cobble >= N) {
                int use = Math.min(dirt, cobble);
                g.put("dirt", use);
                cobble -= use;
            }
            if (cobble > 0) g.merge("cobblestone", cobble, Integer::sum);
            return g;
        }
        if (dirt >= N) return goal;
        boolean pick = false;
        for (String k : have.keySet()) if (k.endsWith("_pickaxe")) pick = true;
        boolean noDirt = !seen.contains("grass_block") && !seen.contains("dirt");
        // (sticky: once cobblestone, it stays so, so the two kinds don't take turns)
        String kind = ("cobblestone".equals(now) || cob >= N || cob > dirt || noDirt || (below && pick)) ? "cobblestone" : "dirt";
        if (!kind.equals(now)) { if (now != null || kind.equals("cobblestone")) note.accept("  temporary blocks: " + kind + (noDirt ? " (no dirt near)" : below ? " (underground)" : "")); now = kind; }
        if (kind.equals("dirt")) return goal;
        Map<String, Integer> g = new LinkedHashMap<>(goal);
        int n = g.get("dirt") - N;
        if (n > 0) g.put("dirt", n); else g.remove("dirt");
        g.merge("cobblestone", N, Integer::sum);
        return g;
    }

    /** Whether {@link #dirtFailed} has switched to cobblestone. */
    public boolean switched() { return noMoreDirt; }

    /** A dirt round failed: no more dirt is gathered, cobblestone instead. False when that is no way out. */
    public boolean dirtFailed() {
        if (noMoreDirt || !kinds.contains("dirt") || !kinds.contains("cobblestone")) return false;
        now = "cobblestone";
        return noMoreDirt = true;
    }

    /** The kind a raised home's pillar is gathered in: the build's temporary kind, as chosen last. */
    public String pillarKind(Map<String, Integer> goal, Map<String, Integer> have, int pillar) {
        String kind = pillarKind(goal, have);
        Map<String, Integer> g = goal(goal, have, Set.of("dirt"), false);
        if (pillarExtra(kind, g, have, pillar) > 0) for (String k : kinds) if (have.getOrDefault(k, 0) >= N && pillarExtra(k, g, have, pillar) == 0) return k;   // (enough for the pillar, and for the build if the way up takes the other kind)
        return kind;
    }

    private String pillarKind(Map<String, Integer> goal, Map<String, Integer> have) {
        boolean dirt = !noMoreDirt && goal.containsKey("dirt") && kinds.contains("dirt") && have.getOrDefault("dirt", 0) >= N;   // (then goal() leaves it at dirt)
        if (now != null && kinds.contains(now) && !dirt) return now;
        String kind = null;
        for (String k : kinds) if (goal.containsKey(k)) { kind = k; break; }
        if (kind == null) kind = "dirt";
        return kind;
    }

    /** How many of {@code kind} the goal is raised by for a pillar of {@code pillar} blocks ({@code goal}: as {@link #goal} gives it now; 0: enough is carried beyond the goal). */
    public static int pillarExtra(String kind, Map<String, Integer> goal, Map<String, Integer> have, int pillar) {
        int spare = Math.max(0, have.getOrDefault(kind, 0) - goal.getOrDefault(kind, 0));
        return spare < pillar ? pillar : 0;   // (on top of the goal; what is spare counts towards the new goal by itself)
    }
}
