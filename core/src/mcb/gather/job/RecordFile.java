package mcb.gather.job;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

/**
 * One record file as text, and how it is read and changed; {@link JobRecord} and {@link WorldFile} say what is in it.
 *
 * <p>Tab-separated lines in UTF-8. Line 1: the kind of file and the format version. Last line: {@code end}; a file without
 * it was cut off while it was written. In a value, a tab, line break or backslash is written {@code \t \n \r \\}.
 * <ul>
 * <li>A line nobody here understands (a newer mod's, a comment, a hand edit gone wrong) is kept as it is.
 * <li>A file of a newer version is read, never written.
 * <li>A damaged file is copied to {@code .damaged-1} (-2, ...) before a new one takes its place; the lines that can still be
 *     read go into the new one, with a comment that names the copy.
 * <li>A new kind of line or a further value at a line's end does not need a new version; a changed meaning does.
 * </ul>
 * Every change locks the file, reads it again, changes the lines and writes it back whole ({@link #change}): nobody's
 * change is lost, and what an object remembers is what is on the disk.
 */
final class RecordFile {
    /** One line: as it was read, until it is changed. */
    static final class Line {
        private String[] raw;
        String[] f;

        private Line(String text) {
            raw = text.split("\t", -1);
            f = new String[raw.length];
            for (int i = 0; i < f.length; i++) f[i] = unescape(raw[i]);
        }

        Line(String... values) {
            raw = f = new String[0];
            set(values);
        }

        /** Changes the first values; what a newer mod wrote behind them stays. */
        void set(String... values) {
            int n = values.length;
            f = Arrays.copyOf(f, Math.max(f.length, n));
            raw = Arrays.copyOf(raw, f.length);
            for (int i = 0; i < n; i++) { f[i] = values[i]; raw[i] = escape(values[i]); }
        }

        boolean is(String key) { return f[0].equals(key); }

        Line copy() { return new Line(toString()); }

        @Override public String toString() { return String.join("\t", raw); }
    }

    final String kind;
    final int version;
    final List<Line> lines = new ArrayList<>();
    RecordStatus status;
    /** What is wrong with the file, or null. */
    String why;

    private RecordFile(String kind, int version, RecordStatus status) {
        this.kind = kind;
        this.version = version;
        this.status = status;
    }

    // ------------------------------------------------------------------------------------------------------ reading

    /** Reads {@code file}, and changes nothing. */
    static RecordFile read(Path file, String kind, int version) throws IOException {
        byte[] b;
        try { b = Files.readAllBytes(file); }
        catch (NoSuchFileException e) { return new RecordFile(kind, version, RecordStatus.MISSING); }
        try { return parse(StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(b)).toString(), kind, version); }
        catch (CharacterCodingException e) {
            RecordFile r = parse(new String(b, StandardCharsets.UTF_8), kind, version);
            if (r.status == RecordStatus.OK) r.damaged("not UTF-8 text");
            return r;
        }
    }

    /** Of a damaged file, all whole lines are there. */
    static RecordFile parse(String text, String kind, int version) {
        if (text.startsWith("\uFEFF")) text = text.substring(1);
        List<String> all = new ArrayList<>(Arrays.asList(text.split("\r?\n", -1)));
        // the last one has no line break: 'end', nothing, or a line cut off in the middle (behind an 'end': added by hand)
        String tail = all.getLast();
        if (!tail.equals("end") && !all.subList(0, all.size() - 1).contains("end")) all.removeLast();
        while (!all.isEmpty() && all.getLast().isBlank()) all.removeLast();
        boolean whole = !all.isEmpty() && all.getLast().equals("end");

        String[] first = all.isEmpty() ? new String[] {""} : all.getFirst().trim().split("\t", -1);
        int v = first.length > 1 && first[0].equals(kind) && first[1].matches("[1-9][0-9]{0,8}") ? Integer.parseInt(first[1]) : 0;
        RecordFile r = new RecordFile(kind, v == 0 ? version : v, v > version ? RecordStatus.NEWER : RecordStatus.OK);
        if (v > version) r.why = "written by a newer mod (format " + v + ", this one knows " + version + ")";
        else if (v == 0) r.damaged("the first line does not say " + kind + " and a version");
        else if (!whole) r.damaged("the last line is not 'end'");
        // (a bad first line that looks like any other one is one: somebody deleted the real first line)
        boolean skip = v > 0 || !first[0].matches("[a-z-]+") || first[0].equals(kind);
        for (int i = skip ? 1 : 0; i < all.size(); i++) if (!all.get(i).equals("end")) r.lines.add(new Line(all.get(i)));
        return r;
    }

    void damaged(String why) {
        status = RecordStatus.DAMAGED;
        this.why = why;
    }

    // ------------------------------------------------------------------------------------------------------ writing

    interface Change<T> { T on(RecordFile now) throws IOException; }

    /** Told by a {@link Change} that did nothing: the file is left as it is. */
    static final class Nothing extends RuntimeException {
        private static final long serialVersionUID = 1;
        final transient Object answer;

        Nothing(Object answer) { super(null, null, false, false); this.answer = answer; }
    }

    private static final Map<Path, ReentrantLock> HERE = new ConcurrentHashMap<>();

    /**
     * Reads {@code file} again, lets {@code change} change its lines, and writes it back, while no other bot, in this
     * process or another, can. Nothing is written if the change throws. Waits at most {@code waitMs} for others, then
     * fails: a client that hangs must not hang this one, and the caller can try again later.
     *
     * <p>A write is forced to the disk, which can take longer than a game tick.
     * @throws NewerVersionException if a newer mod wrote the file: it is left as it is
     */
    @SuppressWarnings({"unchecked", "try"})
    static <T> T change(Path file, String kind, int version, long waitMs, Change<T> change) throws IOException {
        Path at = file.toAbsolutePath().normalize();
        Files.createDirectories(at.getParent());
        long end = System.nanoTime() + waitMs * 1_000_000;
        ReentrantLock here = HERE.computeIfAbsent(at, p -> new ReentrantLock());
        try {
            if (!here.tryLock(waitMs, TimeUnit.MILLISECONDS)) throw new IOException(file + " is being written by another thread");
            try (FileChannel ch = FileChannel.open(beside(at, ".lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE)) {
                FileLock l;
                while ((l = ch.tryLock()) == null) {
                    if (System.nanoTime() > end) throw new IOException(file + " is locked by another client");
                    Thread.sleep(5);
                }
                try (FileLock held = l) {
                    RecordFile now = read(at, kind, version);
                    if (now.status == RecordStatus.NEWER) throw new NewerVersionException(file + ": " + now.why);
                    T answer = change.on(now);
                    now.write(at);
                    return answer;
                }
            } finally { here.unlock(); }
        } catch (Nothing n) {
            return (T) n.answer;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted while waiting for " + file);
        }
    }

    /** Written beside the file, forced to the disk, then renamed: a crash leaves the old file or the new one. */
    private void write(Path file) throws IOException {
        if (status == RecordStatus.DAMAGED) {
            Path copy = aside(file);
            Files.copy(file, copy);
            lines.add(new Line("# the file before this one was damaged (" + why + "): see " + copy.getFileName()));
        }
        StringBuilder sb = new StringBuilder(kind).append('\t').append(version).append('\n');
        for (Line l : lines) sb.append(l).append('\n');
        replace(file, sb.append("end\n").toString().getBytes(StandardCharsets.UTF_8));
        status = RecordStatus.OK;
        why = null;
    }

    static void replace(Path file, byte[] content) throws IOException {
        Path tmp = beside(file, ".tmp");
        try (FileChannel ch = FileChannel.open(tmp, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
            ByteBuffer b = ByteBuffer.wrap(content);
            while (b.hasRemaining()) ch.write(b);
            ch.force(true);
        }
        Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    private static Path beside(Path file, String more) { return file.resolveSibling(file.getFileName() + more); }

    /** The first free name for a damaged file. */
    private static Path aside(Path file) {
        for (int n = 1; ; n++) {
            Path p = beside(file, ".damaged-" + n);
            if (!Files.exists(p)) return p;
        }
    }

    // ------------------------------------------------------------------------------------------------------- values

    /** The first line of this kind, or null. */
    Line line(String key) {
        for (Line l : lines) if (l.is(key)) return l;
        return null;
    }

    /** Changes the first line of this kind, or adds one. */
    void set(String key, String... values) {
        String[] all = new String[values.length + 1];
        all[0] = key;
        System.arraycopy(values, 0, all, 1, values.length);
        Line l = line(key);
        if (l == null) lines.add(new Line(all)); else l.set(all);
    }

    void remove(String key) { lines.removeIf(l -> l.is(key)); }

    static String escape(String s) {
        return s.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n").replace("\r", "\\r");
    }

    static String unescape(String s) {
        if (s.indexOf('\\') < 0) return s;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c != '\\' || i + 1 == s.length()) { sb.append(c); continue; }
            switch (c = s.charAt(++i)) {
                case 't' -> sb.append('\t');
                case 'n' -> sb.append('\n');
                case 'r' -> sb.append('\r');
                case '\\' -> sb.append('\\');
                default -> sb.append('\\').append(c);
            }
        }
        return sb.toString();
    }

    /** {@code s} if it is a name as minecraft:stone. Number ids change between versions of the game and are refused. */
    static String name(String s) {
        if (!s.matches("[a-z0-9_.-]+:[a-z0-9_./-]+")) throw new IllegalArgumentException("not a name like minecraft:stone: " + s);
        return s;
    }
}
