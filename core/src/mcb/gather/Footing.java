package mcb.gather;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.ToIntFunction;

/**
 * (own walker) Which carried block goes into a pillar or bridge: one the build can spare, before one it needs. By a fixed order (dirt first) the
 * build's own temporary dirt went down while spare cobblestone lay beside it, and was gathered again. The needed ones stay allowed as the last
 * resort: a walk may never end for want of a block that is carried. Item names without the namespace; free of Minecraft so that it can be tested.
 */
public final class Footing {
    private Footing() { }

    public static final int HOTBAR = 9;

    private static String key(String item) { return item.replace("minecraft:", ""); }

    /**
     * What to keep of each kind: the goal's count (less {@code slack}: what was gathered on top for the way home, see {@link WalkSlack}) and what
     * the steps still to do put into crafts and furnaces. A slot that takes several kinds counts for each of them. A kind not listed is all spare.
     */
    public static Map<String, Integer> floors(Map<String, Integer> goal, List<Step> steps, ToIntFunction<String> slack) {
        Map<String, Integer> out = new HashMap<>();
        for (var e : goal.entrySet()) out.merge(key(e.getKey()), Math.max(0, e.getValue() - slack.applyAsInt(e.getKey())), Integer::sum);
        for (Step s : steps) {
            Recipe r = s instanceof Step.Craft c ? c.recipe() : s instanceof Step.Smelt m ? m.recipe() : null;
            if (r == null) continue;
            int times = s instanceof Step.Craft c ? c.times() : ((Step.Smelt) s).times();
            for (List<String> slot : r.slots()) for (String k : slot) out.merge(key(k), times, Integer::sum);
        }
        return out;
    }

    /** How many of the carried footing blocks the run can spare: per kind what is above its floor. */
    public static int spare(Map<String, Integer> have, Map<String, Integer> floors) {
        int n = 0;
        for (var e : have.entrySet()) n += Math.max(0, e.getValue() - floors.getOrDefault(key(e.getKey()), 0));
        return n;
    }

    /** Dirt and the like first, cobblestone (a temporary block builds often need) last. */
    private static int rank(String kind) {
        return switch (kind) {
            case "dirt", "coarse_dirt", "netherrack" -> 0;
            case "cobblestone", "cobbled_deepslate" -> 2;
            default -> 1;
        };
    }

    /**
     * The slot to take from, or -1 without any footing: a kind above its floor on the hotbar, then one in the pack ({@code swap}: a pack slot can
     * be swapped in now), then a needed kind, on the hotbar first.
     *
     * @param kinds per slot (the hotbar's 9 first) the footing kind in it, null for anything else
     */
    public static int pick(String[] kinds, int[] counts, Map<String, Integer> floors, boolean swap) {
        Map<String, Integer> have = new HashMap<>();
        for (int i = 0; i < kinds.length; i++) if (kinds[i] != null) have.merge(kinds[i], counts[i], Integer::sum);
        int best = -1, bestScore = Integer.MAX_VALUE;
        for (int i = 0; i < kinds.length; i++) {
            if (kinds[i] == null) continue;
            boolean pack = i >= HOTBAR, spare = have.get(kinds[i]) > floors.getOrDefault(kinds[i], 0);
            if (pack && !swap) continue;
            int tier = !pack ? (spare ? 0 : 2) : spare ? 1 : 3;
            int score = 10 * tier + rank(kinds[i]);
            if (score < bestScore) { best = i; bestScore = score; }
        }
        return best;
    }

    /** The hotbar slot a stack from the pack is swapped into: that of a needed footing kind (the tools stay on the hotbar), else the selected one. */
    public static int swapInto(String[] kinds, int selected) {
        if (kinds[selected] != null) return selected;
        for (int i = 0; i < HOTBAR; i++) if (kinds[i] != null) return i;
        return selected;
    }
}
