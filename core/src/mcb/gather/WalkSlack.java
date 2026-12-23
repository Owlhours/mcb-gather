package mcb.gather;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Blocks the way home uses up. The bot climbs home on blocks it carries (pillars, bridges), often the build's own temporary kind, so it arrives
 * a few short; gathering just those few and climbing home again uses them up again, for ever ("step loop: 200 rounds": 2 dirt short, 100 times).
 * So what a way home took is added to the goal on top (the slack), and on arrival a shortage within the slack is no shortage: the build has what
 * it needs. Per kind: spare dirt does not make up for missing cobblestone. Item names without the namespace.
 */
public final class WalkSlack {
    /** At most this much extra per kind, however often the way home costs more. */
    public static final int MAX = 64;
    private final Map<String, Integer> added = new HashMap<>();
    /** The part of it {@link #raise} added (not the raised home's pillar). */
    private final Map<String, Integer> ways = new HashMap<>();

    private static String key(String item) { return item.replace("minecraft:", ""); }

    public int added(String item) { return added.getOrDefault(key(item), 0); }

    /** The goal was raised by n of the item for the way home (elsewhere: the raised home's pillar). */
    public void note(String item, int n) { if (n > 0) added.merge(key(item), n, Integer::sum); }

    /** The slack of one kind is gathered in another from now on. */
    public void move(String from, String to) {
        Integer n = added.remove(key(from));
        if (n != null) note(to, n);
        Integer w = ways.remove(key(from));
        if (w != null) ways.merge(key(to), w, Integer::sum);
    }

    /** What {@link #giveUp} would take back. */
    public int raised(String item) { return ways.getOrDefault(key(item), 0); }

    /** No more of this kind is to be had: what {@link #raise} added of it is taken back, here and by the caller from the goal. Returns how many. */
    public int giveUp(String item) {
        Integer w = ways.remove(key(item));
        if (w == null) return 0;
        added.merge(key(item), -w, Integer::sum);
        return w;
    }

    /** Short of the raised goal by no more than the slack in every kind: the build itself is not short. */
    public boolean covers(Map<String, Integer> shortBy) {
        if (shortBy.isEmpty()) return false;
        for (var e : shortBy.entrySet()) if (e.getValue() > added(e.getKey())) return false;
        return true;
    }

    /** What to add to the goal: for every kind short, what this way home put down plus 2, up to {@link #MAX} in all. Noted here already. */
    public Map<String, Integer> raise(Map<String, Integer> shortBy, Map<String, Integer> placed) {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (String item : shortBy.keySet()) {
            int used = placed.getOrDefault(key(item), 0), n = Math.min(used + 2, MAX - added(item));
            if (used <= 0 || n <= 0) continue;
            note(item, n);
            ways.merge(key(item), n, Integer::sum);
            out.put(item, n);
        }
        return out;
    }
}
