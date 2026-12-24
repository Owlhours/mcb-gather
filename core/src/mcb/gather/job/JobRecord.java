package mcb.gather.job;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * What the world can't show about one gather-and-build job of one bot, so that a restarted client can go on with it.
 * How far the job is does not belong here: the world and the inventory tell that, and a saved count would disagree with
 * them. What outlives a job (chests, portals, farms, protected boxes) is in the {@link WorldFile}. How a job goes on
 * after somebody changed things: {@link GoingOn}.
 *
 * <p>One file per job and bot, {@code job-<id>.tsv} (how: {@link RecordFile}):
 * <pre>
 * mcb-job      1
 * id           3f0c9a52
 * part         2                                       1 at the first start, one more per restart
 * player       Builder1
 * world        singleplayer:new world                  the key of WorldIdentity
 * dimension    minecraft:overworld                     the build's, wherever the bot is
 * mod          0.9.10                                  the version that ran last
 * schematic    Oak House.schem  SHA-256  SHA-256.schem   name, content, private copy beside this file
 * origin       120  64  -340                           the final corner of the box
 * stage        gather                                  {@link Stage}
 * player-item  minecraft:diamond_pickaxe  1            what the player carried at the very first start; never changed
 * player-left  minecraft:bread  5                      less of it was left at the last {@link #saw}
 * temp         minecraft:overworld  119  64  -341  minecraft:dirt     a temporary block of the bot's, still standing
 * seen-at      minecraft:overworld  131  70  -322      where the bot was at the last {@link #saw}, only to compare with
 * seen-item    minecraft:oak_log  37                   and what it carried
 * budget       2  1  0                                 {@link RestartBudget}: tries since the last progress, deaths, losses
 * lowest       gather  311                             the least ever missing at that stage
 * died         1766361600000                           when it died last: what it carried may still be picked up
 * quit         1766361600000                           the player left the game or the job himself: it waits for him
 * gave-up      1766361600000                           the budget is used up: it waits for the player
 * saved        1766361600000
 * end
 * </pre>
 * Every change is made to the file as it is now, not to what this object remembers, so a stop said through another object
 * is not written away. If a write fails nothing has changed, and the call can be made again. For one thread at a time.
 */
public final class JobRecord {
    public static final int VERSION = 1;
    static final String KIND = "mcb-job";
    /** How long a change waits for another writer. */
    static final long WAIT_MS = 250;
    /** After a death, what lies there may be picked up again: so long the player's share is not lowered. */
    static final long DROPPED_MS = 600_000;

    /** Where the job is. STOPPED: by the player. From DONE and STOPPED nothing goes on. */
    public enum Stage {
        SURVEY, GATHER, HAUL, BUILD, CLEANUP, DONE, STOPPED;

        public boolean over() { return this == DONE || this == STOPPED; }

        String text() { return name().toLowerCase(Locale.ROOT); }

        static Stage of(String text) {
            for (Stage s : values()) if (s.text().equals(text)) return s;
            throw new IllegalArgumentException("no such stage: " + text);
        }
    }

    /** A temporary block the bot put down and has not taken away. */
    public record Temp(String dimension, int x, int y, int z, String block) {
        public Temp { RecordFile.name(dimension); RecordFile.name(block); }

        private List<String> at() { return List.of(dimension, "" + x, "" + y, "" + z); }
    }

    /** Where the bot is and what it carries, by name. */
    public record Seen(String dimension, int x, int y, int z, Map<String, Integer> bag) {
        public Seen { RecordFile.name(dimension); bag = items(bag); }
    }

    /** What {@link #load} found; {@code job} is null if the file can't be used, {@code why} then says why. */
    public record Loaded(RecordStatus status, JobRecord job, String why) { }

    /** What {@link #open} found; {@code unusable}: files that give no job and why, for the player to hear about. */
    public record Open(List<JobRecord> jobs, List<String> unusable) { }

    private final Path file;
    private RecordFile text;

    private JobRecord(Path file, RecordFile text) {
        this.file = file;
        this.text = text;
    }

    /**
     * A new job, saved. {@code carried}: everything in the inventory now, by name. It can't be given again later: at a
     * restart the inventory holds what the bot gathered as well, and that is not the player's.
     * The player's other open jobs in this world are left as if he quit them first: only the newest goes on by itself.
     */
    public static JobRecord create(Path dir, String id, String player, String world, String dimension, String mod, Schematic schematic,
                                   int x, int y, int z, Map<String, Integer> carried, Stage stage, long missing, long now) throws IOException {
        if (!id.matches("[A-Za-z0-9_][A-Za-z0-9_-]{0,63}")) throw new IllegalArgumentException("not a job id: " + id);
        Map<String, Integer> items = items(carried);
        RecordFile.name(dimension);
        List<JobRecord> before = open(dir, world, player).jobs;
        Path file = dir.resolve("job-" + id + ".tsv");
        if (Files.exists(file)) throw new IOException("there is a job " + id + " already");
        for (JobRecord old : before) {
            try { old.ownerQuits(now); } catch (IOException e) { }   // (a newer mod's, or busy: open() names the new one first)
        }
        JobRecord j = new JobRecord(file, null);
        j.text = RecordFile.change(file, KIND, VERSION, WAIT_MS, t -> {
            if (t.status != RecordStatus.MISSING) throw new IOException("there is a job " + id + " already");
            t.set("id", id);
            t.set("part", "1");
            t.set("player", player);
            t.set("world", world);
            t.set("dimension", dimension);
            t.set("mod", mod);
            t.set("schematic", schematic.name(), schematic.sha256(), schematic.copy());
            t.set("origin", "" + x, "" + y, "" + z);
            t.set("stage", stage.text());
            for (var e : items.entrySet()) t.lines.add(new RecordFile.Line("player-item", e.getKey(), "" + e.getValue()));
            RestartBudget b = new RestartBudget();
            b.enter(stage.text(), missing);
            b.to(t);
            t.set("saved", "" + now);
            return t;
        });
        return j;
    }

    // ------------------------------------------------------------------------------------------------------ reading

    /** Reads a job file and changes nothing. A damaged one gives no job: half a list of the player's items would be worse than none. */
    public static Loaded load(Path file) throws IOException {
        RecordFile t = RecordFile.read(file, KIND, VERSION);
        if (t.status == RecordStatus.MISSING || t.status == RecordStatus.DAMAGED) return new Loaded(t.status, null, t.why);
        JobRecord j = new JobRecord(file, t);
        String slip = j.slip();
        // (a newer version may have changed a line's meaning)
        if (slip != null) return new Loaded(t.status == RecordStatus.NEWER ? t.status : RecordStatus.DAMAGED, null, t.why != null ? t.why : slip);
        return new Loaded(t.status, j, t.why);
    }

    /** Reads every value once: what is wrong if one is missing or can't be read, or null. */
    private String slip() {
        try {
            id(); part(); player(); world(); dimension(); mod(); schematic(); origin(); stage(); playersNow(); temps(); seen(); saved();
            RestartBudget.of(text);
            if (text.line("died") != null) Long.parseLong(value("died", 1));
            for (String k : items("player-left").keySet()) if (!playerItems().containsKey(k)) return "player-left without player-item: " + k;
            return null;
        } catch (IllegalArgumentException | IndexOutOfBoundsException e) {
            return "a line can't be read: " + e.getMessage();
        }
    }

    /**
     * The jobs in {@code dir} this player has not finished or stopped in this world, the one saved last first. Those that
     * wait for the player ({@link #waits}) come behind the others, to be offered to him.
     */
    public static Open open(Path dir, String world, String player) throws IOException {
        List<JobRecord> out = new ArrayList<>();
        List<String> unusable = new ArrayList<>();
        if (!Files.isDirectory(dir)) return new Open(out, unusable);
        try (var files = Files.newDirectoryStream(dir, "job-*.tsv")) {
            for (Path p : files) {
                try {
                    Loaded l = load(p);
                    JobRecord j = l.job;
                    if (j == null) unusable.add(p.getFileName() + ": " + l.why);
                    else if (j.stage().over() || !j.world().equals(world) || !j.player().equals(player)) continue;
                    else if (!j.schematic().intact(dir)) unusable.add(p.getFileName() + ": its copy of " + j.schematic().name() + " is missing or changed");
                    else out.add(j);
                } catch (IOException e) {
                    unusable.add(p.getFileName() + ": " + e);
                }
            }
        }
        out.sort(Comparator.comparing(JobRecord::waits).thenComparing(Comparator.comparingLong(JobRecord::saved).reversed()));
        return new Open(out, unusable);
    }

    public String id() { return value("id", 1); }
    /** 1 at the first start, one more per restart. */
    public int part() { return Integer.parseInt(value("part", 1)); }
    public String player() { return value("player", 1); }
    public String world() { return value("world", 1); }
    public String dimension() { return value("dimension", 1); }
    public String mod() { return value("mod", 1); }
    public Schematic schematic() { return new Schematic(value("schematic", 1), value("schematic", 2), value("schematic", 3)); }
    /** x, y, z of the box's lowest corner. */
    public int[] origin() { return new int[] {Integer.parseInt(value("origin", 1)), Integer.parseInt(value("origin", 2)), Integer.parseInt(value("origin", 3))}; }
    public Stage stage() { return Stage.of(value("stage", 1)); }
    public int deaths() { return RestartBudget.of(text).deaths; }
    /** It is not over, but goes on only when the player says so: he quit it, or the budget is used up. */
    public boolean waits() { return text.line("quit") != null || text.line("gave-up") != null; }
    public long saved() { return Long.parseLong(value("saved", 1)); }
    /** False when a newer mod wrote the file: then nothing can be saved. */
    public boolean writable() { return text.status != RecordStatus.NEWER; }

    /** What the player carried at the very first start, by name. */
    public Map<String, Integer> playerItems() { return Collections.unmodifiableMap(items("player-item")); }

    /** How much of that can still be there: what was once used up or taken does not become his again when the bot gets more of it. */
    Map<String, Integer> playersNow() {
        Map<String, Integer> out = items("player-item");
        out.putAll(items("player-left"));
        return out;
    }

    private Map<String, Integer> items(String key) {
        Map<String, Integer> out = new TreeMap<>();
        for (RecordFile.Line l : text.lines) if (l.is(key)) out.put(l.f[1], Integer.parseInt(l.f[2]));
        return out;
    }

    /** The bot's temporary blocks that still stand, as far as it knows. */
    public List<Temp> temps() {
        List<Temp> out = new ArrayList<>();
        for (RecordFile.Line l : text.lines) if (l.is("temp"))
            out.add(new Temp(l.f[1], Integer.parseInt(l.f[2]), Integer.parseInt(l.f[3]), Integer.parseInt(l.f[4]), l.f[5]));
        return out;
    }

    /** What the last {@link #saw} said, or null if there was none. Old: to compare with, never to plan from. */
    public Seen seen() {
        if (text.line("seen-at") == null) return null;
        return new Seen(value("seen-at", 1), Integer.parseInt(value("seen-at", 2)), Integer.parseInt(value("seen-at", 3)), Integer.parseInt(value("seen-at", 4)), items("seen-item"));
    }

    // ------------------------------------------------------------------------------------------------------ changes

    /**
     * The running job comes to {@code stage}. {@code missing}: see {@link RestartBudget}. False, and nothing is changed, if
     * the job is over: whoever ends it first has said how.
     */
    public boolean stage(Stage stage, long missing, long now) throws IOException {
        return change(now, t -> {
            t.set("stage", stage.text());
            if (stage.over()) return true;
            RestartBudget b = RestartBudget.of(t);
            b.enter(stage.text(), missing);
            b.to(t);
            return true;
        }, false);
    }

    /**
     * Asks whether the job may be taken up again by itself, at the stage it was in, after a crash, a disconnect or damage
     * survived, or after a death ({@code died}: ask at once, before the respawn, or a crash at the death screen hides it).
     * If so it is the next part, and the try is saved before this returns, so that a crash right after it counts.
     * Never after the player's stop or quit; and once the answer was STOP it stays so until {@link #ownerGoesOn}.
     * @throws IOException if the try could not be saved: then don't start it, nothing would count it
     */
    public RestartBudget.Decision restart(String mod, boolean died, long missing, RestartBudget.Limits limits, long now) throws IOException {
        return change(now, t -> {
            if (t.line("quit") != null || t.line("gave-up") != null) throw new RecordFile.Nothing(RestartBudget.Decision.STOP);
            RestartBudget b = RestartBudget.of(t);
            RestartBudget.Decision d = b.restart(t.line("stage").f[1], died, missing, limits);
            b.to(t);
            if (died) t.set("died", "" + now);
            if (d == RestartBudget.Decision.STOP) t.set("gave-up", "" + now);
            else nextPart(t, mod);
            return d;
        }, RestartBudget.Decision.STOP);
    }

    /**
     * The player leaves the game or the job himself: it stays as it is, and waits for him. Also when the job is paused and waits
     * for his /mcbc resume ({@link #ownerGoesOn}): a crash in between is not gone on from alone.
     */
    public void ownerQuits(long now) throws IOException {
        change(now, t -> { t.set("quit", "" + now); return true; }, false);
    }

    /** The player says to go on, whatever it waited for: the next part, with a new budget. False if the job is over. */
    public boolean ownerGoesOn(String mod, long missing, long now) throws IOException {
        return change(now, t -> {
            for (String s : List.of("quit", "gave-up", "lowest")) t.remove(s);
            RestartBudget b = new RestartBudget();
            b.enter(t.line("stage").f[1], missing);
            b.to(t);
            nextPart(t, mod);
            return true;
        }, false);
    }

    private static void nextPart(RecordFile t, String mod) {
        t.set("part", "" + (Integer.parseInt(t.line("part").f[1]) + 1));
        t.set("mod", mod);
    }

    /** Temporary blocks put down and taken away since the last call, saved together: a save goes to the disk, so not one per block. */
    public void temps(Collection<Temp> placed, Collection<Temp> removed, long now) throws IOException {
        change(now, t -> { temps(t, placed, removed); return true; }, false);
    }

    private static void temps(RecordFile t, Collection<Temp> placed, Collection<Temp> removed) {
        Set<List<String>> off = new HashSet<>();
        for (Temp p : removed) off.add(p.at());
        Map<List<String>, Temp> on = new LinkedHashMap<>();
        for (Temp p : placed) { off.add(p.at()); on.put(p.at(), p); }
        t.lines.removeIf(l -> l.is("temp") && l.f.length > 4 && off.contains(List.of(l.f[1], l.f[2], l.f[3], l.f[4])));
        for (Temp p : on.values()) t.lines.add(new RecordFile.Line("temp", p.dimension, "" + p.x, "" + p.y, "" + p.z, p.block));
    }

    /**
     * Saves where the bot is and what it carries, now and then. What the player had at the first start and is not carried now
     * is not his any more when the bot gets some again; but not within {@link #DROPPED_MS} of a death.
     */
    public void saw(Seen seen, long now) throws IOException { saw(seen, List.of(), now); }

    void saw(Seen seen, Collection<Temp> tempsGone, long now) throws IOException {
        change(now, t -> {
            temps(t, List.of(), tempsGone);
            t.set("seen-at", seen.dimension, "" + seen.x, "" + seen.y, "" + seen.z);
            t.remove("seen-item");
            for (var e : seen.bag.entrySet()) t.lines.add(new RecordFile.Line("seen-item", e.getKey(), "" + e.getValue()));
            RecordFile.Line died = t.line("died");
            if (died != null && now - Long.parseLong(died.f[1]) < DROPPED_MS) return true;
            Map<String, Integer> left = new JobRecord(file, t).playersNow(), first = new JobRecord(file, t).items("player-item");
            t.remove("player-left");
            for (var e : left.entrySet()) {
                int n = Math.min(e.getValue(), seen.bag.getOrDefault(e.getKey(), 0));
                if (n < first.get(e.getKey())) t.lines.add(new RecordFile.Line("player-left", e.getKey(), "" + n));
            }
            return true;
        }, false);
    }

    /** Changes the file as it is now; {@code over} is the answer, and nothing changes, if the job there is over. */
    private <T> T change(long now, RecordFile.Change<T> c, T over) throws IOException {
        RecordFile[] after = new RecordFile[1];
        T answer = RecordFile.change(file, KIND, VERSION, WAIT_MS, t -> {
            String slip = t.status == RecordStatus.OK ? new JobRecord(file, t).slip() : null;
            if (slip != null) t.damaged(slip);
            // (gone or damaged under the running job: what it remembers is better, but for an end or a quit said since)
            if (t.status != RecordStatus.OK) {
                List<RecordFile.Line> there = List.copyOf(t.lines);
                t.lines.clear();
                for (RecordFile.Line l : text.lines) t.lines.add(l.copy());
                for (RecordFile.Line l : there)
                    if (l.f.length > 1 && (l.is("quit") || l.is("gave-up") || l.is("stage") && (l.f[1].equals(Stage.DONE.text()) || l.f[1].equals(Stage.STOPPED.text())))) t.set(l.f[0], l.f[1]);
            }
            after[0] = t;
            if (Stage.of(t.line("stage").f[1]).over()) throw new RecordFile.Nothing(over);
            T a = c.on(t);
            t.set("saved", "" + now);
            return a;
        });
        text = after[0];
        return answer;
    }

    private String value(String key, int i) {
        RecordFile.Line l = text.line(key);
        if (l == null) throw new IllegalArgumentException("no line '" + key + "'");
        return l.f[i];
    }

    /** Checked names, sorted, without what there is none of. */
    static Map<String, Integer> items(Map<String, Integer> items) {
        Map<String, Integer> out = new TreeMap<>();
        for (var e : items.entrySet()) if (e.getValue() > 0) out.put(RecordFile.name(e.getKey()), e.getValue());
        return Collections.unmodifiableMap(out);
    }
}
