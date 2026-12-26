package mcb.gather;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * How long the game takes to break each natural block with each tool, and how long the tools last. The planner knows no
 * game classes, so the client reads this from the running game and hands it over ({@link Planner#digSpeeds}); without it
 * the planner makes no tool it could do without.
 *
 * @param ticks natural block -> tool ({@link #HAND} for the bare hand) -> ticks to break one; tools no faster than the hand may be left out
 * @param uses  tool -> how many blocks a new one breaks
 */
public record DigSpeeds(Map<String, Map<String, Integer>> ticks, Map<String, Integer> uses) {
    public static final String HAND = "";

    /**
     * The game's ticks to break a block: each tick does speed / hardness / 30 of it, or / 100 when the block drops
     * nothing for what is held.
     */
    public static int breakTicks(float hardness, float speed, boolean drops) {
        return Math.max(1, (int) Math.ceil(hardness * (drops ? 30 : 100) / speed));
    }

    /**
     * The slot (9 to 35) of a carried {@code tool} to bring to the hotbar, when none is there: the first of several broke, or
     * something was swapped into its place. -1: nothing to do. {@code slots}: the item in each of the 36 slots, the hotbar first.
     */
    public static int offHotbar(List<String> slots, String tool) {
        int i = slots.indexOf(tool);
        return i < 9 ? -1 : i;
    }

    /** Ticks for one of the source's blocks (the first: the kind the planner counts on) with {@code tool}; the hand's when the tool does not help. */
    int ticks(Source s, String tool) {
        if (s.blocks().isEmpty()) return 0;   // (hunted, not dug: Step.Hunt)
        Map<String, Integer> t = ticks.getOrDefault(s.blocks().get(0), Map.of());
        return t.getOrDefault(tool, t.getOrDefault(HAND, 0));
    }

    /**
     * The {@link #fastest} for a dig of {@code n} items, null when the block drops without one and it saves less than 30 s on it: a tool on the hotbar changes the ways Baritone
     * digs, and for one block of sand it dug itself in with the shovel.
     */
    public String worthHolding(Source s, int n, Collection<String> carried) {
        String t = fastest(s, carried);
        return t != null && (!s.tools().isEmpty() || n * Sources.blocksPerItem(s.blocks().get(0), s.item()) * (ticks(s, HAND) - ticks(s, t)) >= Planner.WORTH) ? t : null;
    }

    /** The carried tool that breaks the source's blocks fastest and gets their drop; null when none beats the bare hand. */
    public String fastest(Source s, Collection<String> carried) {
        String best = null;
        for (String t : carried) {
            if (!uses.containsKey(t) || !s.tools().isEmpty() && !s.tools().contains(t)) continue;
            int d = ticks(s, t) - ticks(s, best == null ? HAND : best);
            if (d < 0 || d == 0 && best != null && t.compareTo(best) < 0) best = t;
        }
        return best;
    }
}
