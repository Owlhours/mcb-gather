package mcb.gather.job;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What the bots know about one world and what outlives a job: chests, furnaces and their load, tables, portals, shelters,
 * farms, protected boxes, danger places. One file per world key, shared by every bot on this computer (how it is written:
 * {@link RecordFile}):
 * <pre>
 * mcb-world  1
 * world      singleplayer:new world
 * place      chest@minecraft:overworld@118,64,-338  chest  minecraft:overworld  118 64 -338  bot:Builder1  3f0c9a52  1766361600000  use=supply
 * end
 * </pre>
 * A place line: id, kind, dimension, position or box, owner, the job it ends with ({@code -}: none), time, details
 * ({@link Place}). What is in a chest is not here: the bot looks. The caches' contents, and who has claimed which work, are
 * in the bulk ledger.
 *
 * <p>The caller of a change names the line as it read it; if another bot has changed it since, it is left alone. So no bot
 * can write back an old copy of another's line.
 *
 * <p>A save deleted and made again under the same name has the same key and finds the old places: check them on arrival.
 */
public final class WorldFile {
    public static final int VERSION = 1;
    static final String KIND = "mcb-world";
    /** How long a change waits for another client's before it fails. */
    static final long WAIT_MS = 250;

    /**
     * The file as read. {@code why}: what is wrong with it, or null; of a damaged one the places that can still be read are here.
     * {@code unreadable}: place lines nobody can use (a slip in a hand edit). One may be a protected box: tell the player.
     */
    public record State(RecordStatus status, List<Place> places, List<String> unreadable, String why) {
        /** The places of this kind in this dimension that have not expired. */
        public List<Place> places(String kind, String dimension, long now) {
            return places.stream().filter(p -> p.kind().equals(kind) && p.dimension().equals(dimension) && !p.expired(now)).toList();
        }

        public Place place(String id) {
            for (Place p : places) if (p.id().equals(id)) return p;
            return null;
        }

        /** Where nothing may be dug or built: protected boxes and farms, whoever's they are. */
        public List<Place> closed(String dimension, long now) {
            return places.stream().filter(p -> p.dimension().equals(dimension) && (p.kind().equals(Place.PROTECTED) || p.kind().equals(Place.FARM)) && !p.expired(now)).toList();
        }
    }

    /** {@code before}: the place as it was read, null to add one. {@code after}: null to take it off. */
    public record Change(Place before, Place after) { }

    public final Path file;
    private final String world;

    /** {@code world}: the key of WorldIdentity, such as {@code singleplayer:new world}. */
    public WorldFile(Path dir, String world) {
        this.world = world;
        file = dir.resolve(fileName(world));
    }

    /** Readable, and different for keys that differ only in what a file name can't hold. */
    static String fileName(String world) {
        String s = world.replaceAll("[^A-Za-z0-9.-]+", "_");
        return "world-" + (s.length() > 60 ? s.substring(0, 60) : s) + "-" + Schematic.hash(world.getBytes(StandardCharsets.UTF_8)).substring(0, 12) + ".tsv";
    }

    // ------------------------------------------------------------------------------------------------------ reading

    /** Reads the file and changes nothing. No lock: a rename puts a whole file in its place, so this sees the old or the new one. */
    public State read() throws IOException {
        RecordFile t = RecordFile.read(file, KIND, VERSION);
        checkWorld(t);
        Map<String, Place> out = new LinkedHashMap<>();
        List<String> unreadable = new ArrayList<>();
        for (RecordFile.Line l : t.lines) {
            Place p = Place.of(l);
            if (p != null) out.putIfAbsent(p.id(), p);
            else if (l.is("place")) unreadable.add(l.toString());
        }
        return new State(t.status, List.copyOf(out.values()), unreadable, t.why);
    }

    private void checkWorld(RecordFile t) throws IOException {
        RecordFile.Line l = t.line("world");
        if (l != null && l.f.length > 1 && !l.f[1].equals(world)) throw new IOException(file + " is about another world: " + l.f[1]);
    }

    // ------------------------------------------------------------------------------------------------------ changes

    /** Adds a place. False if there is one with this id: read it, it may be another bot's. */
    public boolean add(Place p) throws IOException { return apply(List.of(new Change(null, p))).isEmpty(); }

    /** Puts {@code now} in the place of {@code asRead}. False if that line has been changed or removed since it was read. */
    public boolean replace(Place asRead, Place now) throws IOException { return apply(List.of(new Change(asRead, now))).isEmpty(); }

    /** Takes a place off. False if that line has been changed or removed since it was read. */
    public boolean remove(Place asRead) throws IOException { return apply(List.of(new Change(asRead, null))).isEmpty(); }

    /** Makes all these changes with one write; returns those that were not made, because the line is not as it was read any more. */
    public List<Change> apply(List<Change> changes) throws IOException {
        if (changes.isEmpty()) return List.of();
        return change(t -> {
            List<Change> not = new ArrayList<>();
            for (Change c : changes) {
                Place there = c.before == null ? null : find(t, c.before.id());
                boolean moved = c.after != null && (c.before == null || !c.after.id().equals(c.before.id()));
                if (c.before != null && !c.before.equals(there) || moved && find(t, c.after.id()) != null) { not.add(c); continue; }
                // (every line with this id: a hand edit may have left two)
                int at = t.lines.size();
                if (c.before != null) for (int i = t.lines.size() - 1; i >= 0; i--) {
                    Place p = Place.of(t.lines.get(i));
                    if (p != null && p.id().equals(c.before.id())) t.lines.remove(at = i);
                }
                if (c.after != null) t.lines.add(at, new RecordFile.Line(c.after.line()));
            }
            if (not.size() == changes.size()) throw new RecordFile.Nothing(not);
            return not;
        });
    }

    private static Place find(RecordFile t, String id) {
        for (RecordFile.Line l : t.lines) {
            Place p = Place.of(l);
            if (p != null && p.id().equals(id)) return p;
        }
        return null;
    }

    /** Takes off what ends with {@code job}, and every place that has expired. */
    public void endJob(String job, long now) throws IOException {
        change(t -> {
            if (!t.lines.removeIf(l -> { Place p = Place.of(l); return p != null && (job.equals(p.job()) || p.expired(now)); })) throw new RecordFile.Nothing(null);
            return null;
        });
    }

    private <T> T change(RecordFile.Change<T> c) throws IOException {
        return RecordFile.change(file, KIND, VERSION, WAIT_MS, t -> {
            checkWorld(t);
            if (t.line("world") == null) t.lines.addFirst(new RecordFile.Line("world", world));
            return c.on(t);
        });
    }
}
