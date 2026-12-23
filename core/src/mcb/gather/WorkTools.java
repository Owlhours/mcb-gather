package mcb.gather;

import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/** (MCB_TOOLWORK) Which hoe or shovel a gather run gets for a build's farmland or dirt paths, and how many. Item ids without the namespace. */
public final class WorkTools {
    private WorkTools() { }

    private static final List<String> TIERS = List.of("netherite", "diamond", "iron", "copper", "stone", "golden", "wooden");
    /** What one stone tool gives, a little left for the game's own wear on the way. */
    static final int STONE_USES = 130;

    /** Uses to have for {@code cells}: a quarter more, for farmland that dries out or is trampled and is worked again. */
    static int uses(int cells) { return cells + (cells + 3) / 4; }

    /**
     * What goes on the goal: an item id and how many of it, all told. {@code kind}: "_hoe" or "_shovel". {@code left}: the uses left in the
     * tools carried (id -> sum), {@code carried}: how many of each, {@code stored}: whether a container of the base or a supply holds one.
     * One carried that will do, else a stored one, else stone ones: one more than the cells need, as digging dirt or leaves wears one down on the way.
     */
    public static Map.Entry<String, Integer> goal(String kind, int cells, Map<String, Integer> left, Map<String, Integer> carried, Predicate<String> stored) {
        int uses = uses(cells);
        // (the way there digs dirt with the shovel and cuts leaves with the hoe: as many uses again, and some more)
        for (String t : TIERS) if (left.getOrDefault(t + kind, 0) >= 2 * uses + 64) return Map.entry(t + kind, carried.getOrDefault(t + kind, 1));
        if (uses <= STONE_USES) for (String t : TIERS) {
            if (t.equals("golden") || t.equals("wooden") || t.equals("stone")) continue;   // (a stone one is on the goal anyway, and storage covers it there)
            if (stored.test(t + kind)) return Map.entry(t + kind, 1 + carried.getOrDefault(t + kind, 0));
        }
        // (stone ones carried that did not pass above may be worn: the new ones come on top)
        return Map.entry("stone" + kind, 1 + (uses + STONE_USES - 1) / STONE_USES + carried.getOrDefault("stone" + kind, 0));
    }
}
