package mcb.gather.job;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * One line of the {@link WorldFile}: something at a place that outlives a restart. A hint, to be checked on arrival.
 *
 * @param id    kind, dimension and position ({@link #id}), so the same coordinates in two dimensions are two places
 * @param kind  one of the names below; a newer mod may know more
 * @param box   its lowest and highest corner; for a single block both are the same. A double chest is one place with both cells
 * @param owner {@link #PLAYER} or {@link #bot}
 * @param job   the job it ends with, or null if it outlives the job
 * @param more  what else is known, by name: {@code use=supply} of a chest the bot may take everything from, {@code load=} and {@code fuel=} of a furnace,
 *              {@code to=minecraft:the_nether 12 70 -3} (a portal's other end), {@code gate=}, {@code animals=} and
 *              {@code harvested=} of a farm, {@code until=} of a danger place (milliseconds). A null value: the name alone
 */
public record Place(String id, String kind, String dimension, Box box, String owner, String job, long time, Map<String, String> more) {
    public static final String CHEST = "chest", FURNACE = "furnace", TABLE = "table", PORTAL = "portal", SHELTER = "shelter", FARM = "farm",
        PROTECTED = "protected", DANGER = "danger";
    public static final String PLAYER = "player";

    /** Corners in any order; both belong to the box. */
    public record Box(int x0, int y0, int z0, int x1, int y1, int z1) {
        public Box {
            int a = Math.min(x0, x1), b = Math.min(y0, y1), c = Math.min(z0, z1);
            x1 = Math.max(x0, x1); y1 = Math.max(y0, y1); z1 = Math.max(z0, z1);
            x0 = a; y0 = b; z0 = c;
        }

        public static Box at(int x, int y, int z) { return new Box(x, y, z, x, y, z); }

        public boolean contains(int x, int y, int z) { return x >= x0 && x <= x1 && y >= y0 && y <= y1 && z >= z0 && z <= z1; }

        String text() {
            String a = x0 + " " + y0 + " " + z0;
            return x0 == x1 && y0 == y1 && z0 == z1 ? a : a + " " + x1 + " " + y1 + " " + z1;
        }

        static Box of(String text) {
            int[] v = Arrays.stream(text.trim().split(" +")).mapToInt(Integer::parseInt).toArray();
            if (v.length == 3) return at(v[0], v[1], v[2]);
            if (v.length == 6) return new Box(v[0], v[1], v[2], v[3], v[4], v[5]);
            throw new IllegalArgumentException("neither a position nor a box: " + text);
        }
    }

    public Place {
        RecordFile.name(dimension);
        if (job != null && job.equals("-")) throw new IllegalArgumentException("a job named '-'");
        for (String k : more.keySet()) if (k.isEmpty() || k.indexOf('=') >= 0) throw new IllegalArgumentException("not a name for a detail: '" + k + "'");
        more = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(more));
        if (more.containsKey("until")) Long.parseLong(more.get("until"));
    }

    /** A new place; {@code job} null if it outlives the job. */
    public static Place of(String kind, String dimension, Box box, String owner, String job, long now) {
        return new Place(id(kind, dimension, box), kind, dimension, box, owner, job, now, Map.of());
    }

    public static String id(String kind, String dimension, Box box) { return kind + "@" + dimension + "@" + box.text().replace(' ', ','); }

    /** The owner's name for a bot (a player may be called "player"). */
    public static String bot(String playerName) { return "bot:" + playerName; }

    /** This with one detail changed (null: taken off). */
    public Place with(String detail, String value, long now) {
        Map<String, String> m = new LinkedHashMap<>(more);
        if (value == null) m.remove(detail); else m.put(detail, value);
        return new Place(id, kind, dimension, box, owner, job, now, m);
    }

    /** This at another place. */
    public Place at(Box box, long now) { return new Place(id(kind, dimension, box), kind, dimension, box, owner, job, now, more); }

    /** Whether it has expired at {@code now} (only what has an {@code until} does). */
    public boolean expired(long now) { return more.containsKey("until") && Long.parseLong(more.get("until")) <= now; }

    String[] line() {
        String[] f = new String[8 + more.size()];
        int i = 0;
        for (String s : new String[] {"place", id, kind, dimension, box.text(), owner, job == null ? "-" : job, "" + time}) f[i++] = s;
        for (var e : more.entrySet()) f[i++] = e.getValue() == null ? e.getKey() : e.getKey() + "=" + e.getValue();
        return f;
    }

    /** The place on a line, or null if it can't be read as one. */
    static Place of(RecordFile.Line l) {
        if (!l.is("place")) return null;
        try {
            Map<String, String> more = new LinkedHashMap<>();
            for (int i = 8; i < l.f.length; i++) {
                String d = l.f[i];
                int eq = d.indexOf('=');
                if (!d.isEmpty()) more.put(eq < 0 ? d : d.substring(0, eq), eq < 0 ? null : d.substring(eq + 1));
            }
            return new Place(l.f[1], l.f[2], l.f[3], Box.of(l.f[4]), l.f[5], l.f[6].equals("-") ? null : l.f[6], Long.parseLong(l.f[7]), more);
        } catch (IllegalArgumentException | IndexOutOfBoundsException e) {
            return null;
        }
    }
}
