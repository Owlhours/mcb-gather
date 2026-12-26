package mcb.gather.bulk;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;

/**
 * The bulk-gathering ledger on disk: every cache (a container a run put material in, near where it was gathered, or at
 * the build site), who owns it, for which build, where it is and what is in it. Written as the run goes, so a run
 * started again knows what the one before it stored.
 *
 * <p>One plain TSV file, hand-readable and hand-editable; every change reads the file, applies the change and writes
 * it back whole (through a temporary file and a rename) under a lock file, so two clients sharing one ledger don't
 * lose each other's changes. A line:
 * <pre>
 * cache  id  owner  build  role  dim  x y z  item=n,item=n  updatedMs
 * </pre>
 * role: "cache" (at the dig), "depot" (at the build site) or "box" (a shulker box standing in the world).
 * A line that is not such a row (another kind, too few or too many fields, a number that is none) counts for nothing
 * and is written back as it was.
 */
public final class Ledger {
    public record Cache(String id, String owner, String build, String role, String dim, int x, int y, int z, Map<String, Integer> items, long updated) {
        public Cache {
            items = new TreeMap<>(items);
            items.values().removeIf(v -> v <= 0);
        }

        public int total() {
            int n = 0;
            for (int v : items.values()) n += v;
            return n;
        }
    }

    public final Path file;

    public Ledger(Path file) { this.file = file; }

    /** Every cache in the file (none when there is no file). */
    public List<Cache> read() {
        synchronized (Ledger.class) {
            return withLock(null);
        }
    }

    /** Reads, changes and writes back, under the lock; returns what was written. */
    public List<Cache> update(Consumer<List<Cache>> change) {
        synchronized (Ledger.class) {
            return withLock(change);
        }
    }

    /** Records each of these, replacing an entry of the same id. */
    public void put(Cache... caches) {
        update(all -> { for (Cache c : caches) put(all, c); });
    }

    public void remove(String id) { update(all -> all.removeIf(c -> c.id().equals(id))); }

    private static void put(List<Cache> all, Cache c) {
        all.removeIf(o -> o.id().equals(c.id()));
        all.add(c);
    }

    /** Ledger ids: "<dim>@x,y,z" (one entry per container, whoever fills it). */
    public static String id(String dim, int x, int y, int z) { return dim + "@" + x + "," + y + "," + z; }

    private List<Cache> withLock(Consumer<List<Cache>> change) {
        try {
            Path dir = file.toAbsolutePath().getParent();
            if (dir != null) Files.createDirectories(dir);
            Path lock = file.resolveSibling(file.getFileName() + ".lock");
            try (FileChannel ch = FileChannel.open(lock, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                 FileLock l = ch.lock()) {
                List<String> other = new ArrayList<>();
                List<Cache> all = parse(Files.exists(file) ? Files.readAllLines(file, StandardCharsets.UTF_8) : List.of(), other);
                if (change == null) return all;
                change.accept(all);
                Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
                Files.writeString(tmp, format(all, other), StandardCharsets.UTF_8);
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                return all;
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static final String HEADER = "# mcb gather ledger";

    /** The rows of the file; the other lines (but the header) go into {@code other}. */
    static List<Cache> parse(List<String> lines, List<String> other) {
        List<Cache> all = new ArrayList<>();
        for (String line : lines) {
            if (line.isBlank() || line.startsWith(HEADER)) continue;
            String[] f = line.split("\t", -1);
            if (!f[0].equals("cache") || f.length != 9) { other.add(line); continue; }
            try {
                String[] xyz = f[6].trim().split(" +");
                put(all, new Cache(f[1], f[2], f[3], f[4], f[5], Integer.parseInt(xyz[0]), Integer.parseInt(xyz[1]), Integer.parseInt(xyz[2]),
                    items(f[7]), Long.parseLong(f[8].trim())));
            } catch (RuntimeException e) {
                other.add(line);   // (a hand edit gone wrong: that line does not count, but is kept)
            }
        }
        return all;
    }

    private static Map<String, Integer> items(String text) {
        Map<String, Integer> out = new TreeMap<>();
        for (String kv : text.split(",")) {
            if (kv.isBlank()) continue;
            int eq = kv.indexOf('=');
            if (eq <= 0) throw new IllegalArgumentException(kv);
            int n = Integer.parseInt(kv.substring(eq + 1).trim());
            if (n > 0) out.merge(kv.substring(0, eq).trim(), n, Integer::sum);
        }
        return out;
    }

    static String format(List<Cache> all, List<String> other) {
        StringBuilder sb = new StringBuilder(HEADER + " v1: cache id owner build role dim x_y_z items updatedMs\n");
        for (Cache c : all) {
            StringBuilder it = new StringBuilder();
            for (var e : c.items().entrySet()) it.append(it.length() == 0 ? "" : ",").append(e.getKey()).append('=').append(e.getValue());
            sb.append(String.join("\t", "cache", c.id(), clean(c.owner()), clean(c.build()), c.role(), c.dim(), c.x() + " " + c.y() + " " + c.z(), it, Long.toString(c.updated()))).append('\n');
        }
        for (String line : other) sb.append(line).append('\n');
        return sb.toString();
    }

    /** A name with a tab or a line break in it (a schematic's file name) would break its line. */
    private static String clean(String s) { return s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' '); }
}
