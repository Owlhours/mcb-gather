package mcb.gather;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** What a plan makes on lava or fetches from the Nether, in words: said before a build sets out . */
public final class Special {
    private Special() { }

    /**
     * The plan's trip if a second one would be for nothing: it asks of every good as much as the last one was sent for ({@code sent}:
     * item -> count, null before a trip). Else null.
     */
    public static Step.Trip inVain(List<Step> steps, Map<String, Integer> sent) {
        if (sent != null) for (Step s : steps)
            if (s instanceof Step.Trip t && t.items().entrySet().stream().allMatch(e -> e.getValue() >= sent.getOrDefault(e.getKey(), Integer.MAX_VALUE))) return t;
        return null;
    }

    /** Null when the plan does neither. */
    public static String text(List<Step> steps) {
        int obsidian = 0;
        Map<String, Integer> nether = new LinkedHashMap<>();
        for (Step s : steps) {
            if (s instanceof Step.Obsidian o) obsidian += o.count();
            else if (s instanceof Step.Trip t) t.items().forEach((k, n) -> nether.merge(k, n, Integer::sum));
        }
        List<String> parts = new ArrayList<>();
        if (obsidian > 0) parts.add("make " + obsidian + " obsidian on a lava pool");
        if (!nether.isEmpty()) {
            List<String> goods = new ArrayList<>();
            nether.forEach((k, n) -> goods.add(n + " " + k));
            parts.add("go to the Nether for " + String.join(", ", goods));
        }
        return parts.isEmpty() ? null : "On the way it will " + String.join(", and ", parts) + ".";
    }
}
