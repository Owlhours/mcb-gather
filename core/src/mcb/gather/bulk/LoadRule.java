package mcb.gather.bulk;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.ToIntFunction;

/**
 * The game-free rules of bulk gathering (a build whose material is more than one inventory load; below that nothing
 * changes): when a run is one, how much it goes for at a time, and what of the inventory may be put away.
 * Items are plain ids; {@code stack} gives an item's stack size.
 */
public final class LoadRule {
    private LoadRule() { }

    /** Slots of a 36-slot inventory one load may fill: the rest is tools, the table, food and room for pickups. */
    public static final int LOAD_SLOTS = 24;

    /** Inventory slots {@code items} fills. */
    public static int slots(Map<String, Integer> items, ToIntFunction<String> stack) {
        int n = 0;
        for (var e : items.entrySet()) {
            int max = Math.max(1, stack.applyAsInt(e.getKey()));
            n += (Math.max(0, e.getValue()) + max - 1) / max;
        }
        return n;
    }

    /** Whether material of this many slots is gathered in bulk: more than one load, and more than {@code minSlots}. */
    public static boolean bulk(int slots, int minSlots) { return slots > Math.max(LOAD_SLOTS, minSlots); }

    /** {@code goal} less {@code have}: what is left of it, in the goal's order. */
    public static Map<String, Integer> less(Map<String, Integer> goal, Map<String, Integer> have) {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (var e : goal.entrySet()) {
            int n = e.getValue() - have.getOrDefault(e.getKey(), 0);
            if (n > 0) out.put(e.getKey(), n);
        }
        return out;
    }

    /**
     * The part of {@code need} to get next: at most {@code slots} slots of it (the last item cut to what fits), so that
     * it and what it is made of can be carried at once. {@code free} (what is carried and stays carried, what storage
     * holds) takes no room of it and is always in.
     */
    public static Map<String, Integer> batch(Map<String, Integer> need, Map<String, Integer> free, ToIntFunction<String> stack, int slots) {
        Map<String, Integer> out = new LinkedHashMap<>();
        int left = Math.max(1, slots);
        for (var e : need.entrySet()) {
            int max = Math.max(1, stack.applyAsInt(e.getKey()));
            int had = Math.min(e.getValue(), free.getOrDefault(e.getKey(), 0));
            int more = Math.min(e.getValue() - had, left * max);
            left -= (more + max - 1) / max;
            if (had + more > 0) out.put(e.getKey(), had + more);
        }
        return out;
    }

    /** How many of an item a deposit leaves in the inventory at least, whatever the plan uses: the temporary blocks,
     *  a chest for the next cache, the stations, fuel and light. */
    public static int keep(String item) {
        return switch (item) {
            case "dirt" -> 64;   // (32 temporary blocks and as many to get home with: the dig is often below the site)
            case "cobblestone" -> 32;
            case "chest" -> 2;
            case "crafting_table", "furnace" -> 1;
            case "coal", "charcoal" -> 16;
            case "torch" -> 64;
            default -> 0;
        };
    }

    /** What of {@code carried} may be put away: all but {@link #keep} and what the plan's steps use ({@code uses}). */
    public static Map<String, Integer> spare(Map<String, Integer> carried, Map<String, Integer> uses) {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (var e : carried.entrySet()) {
            int n = e.getValue() - Math.max(keep(e.getKey()), uses.getOrDefault(e.getKey(), 0));
            if (n > 0) out.put(e.getKey(), n);
        }
        return out;
    }

    /** The goal the scaffolding rule goes by while loads are carried to the site: the temporary blocks ({@code temps} of
     *  dirt or cobblestone) may be spent on the way there (the plan gets them again). */
    public static Map<String, Integer> spendable(Map<String, Integer> goal, int temps) {
        Map<String, Integer> out = new LinkedHashMap<>(goal);
        for (String k : new String[] {"dirt", "cobblestone"}) out.computeIfPresent(k, (i, n) -> n > temps ? n - temps : null);
        return out;
    }

    /** A deposit that frees at least a slot's worth: a stack of something, or 64 items. */
    public static boolean worthDeposit(Map<String, Integer> give, ToIntFunction<String> stack) {
        int n = 0;
        for (var e : give.entrySet()) {
            if (e.getValue() >= Math.max(1, stack.applyAsInt(e.getKey()))) return true;
            n += e.getValue();
        }
        return n >= 64;
    }
}
