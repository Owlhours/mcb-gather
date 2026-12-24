package mcb.gather.recover;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;
import mcb.gather.Books;
import mcb.gather.Planner;

/**
 * {@link Progress} over recorded runs (rec.tsv.gz, docs/RECORDING.md), one line each: rounds, the round of the first report, how many, the step
 * then. A recording has the goal and the inventory, not the stations near, the blocks in sight or storage: "bare" is the same count with no
 * station at hand, for how much the first of these matters. "small steps": the round {@link SmallSteps} first said something, and of what. Needs MCB_VANILLA_DATA.
 */
final class ProgressReplay {
    record Round(int n, long tick, String step) { }
    record Result(int rounds, int first, int reports, String step, int bare, int small, String of, long still) { }

    private static final Pattern GOAL = Pattern.compile("\"goal\"\\s*:\\s*\\{([^}]*)}"), PAIR = Pattern.compile("\"([^\"]+)\"\\s*:\\s*(\\d+)"), ROUND = Pattern.compile("round (\\d+): (.*)");

    public static void main(String[] a) throws IOException {
        Books b = Books.game();
        if (b == null) throw new IllegalStateException("MCB_VANILLA_DATA does not name the game's data folder");
        System.out.println("run\trounds\tfirst\treports\tbare\tstep\tsmall steps\tof\tstandstill at s");
        for (String f : a) {
            Result r = replay(b, text(Path.of(f)));
            Path p = Path.of(f).toAbsolutePath();
            System.out.println((p.endsWith("rec.tsv.gz") ? p.getParent().getFileName().toString() : p.getFileName().toString().replace(".rec.tsv.gz", "")) + "\t" + r.rounds + "\t" + r.first + "\t" + r.reports + "\t" + r.bare + "\t" + r.step + "\t" + r.small + "\t" + r.of + "\t" + r.still);
        }
    }

    /** What the file holds up to its last flush (a killed run has no gzip end). */
    static String text(Path p) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (InputStream in = new GZIPInputStream(new ByteArrayInputStream(Files.readAllBytes(p)))) {
            byte[] buf = new byte[1 << 16];
            for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
        } catch (EOFException e) { /* killed */ }
        return out.toString(StandardCharsets.UTF_8);
    }

    static Result replay(Books b, String text) {
        Map<String, Integer> goal = new LinkedHashMap<>();
        TreeMap<Long, Map<String, Integer>> inv = new TreeMap<>();
        inv.put(Long.MIN_VALUE, Map.of());
        List<Round> rounds = new ArrayList<>();
        long start = -1, end = -1;
        for (String line : text.split("\n")) {
            String[] c = line.split("\t");
            if (c[0].equals("E") && c.length > 2 && start < 0 && c[2].equals("gather_start")) start = Long.parseLong(c[1]);
            // (the gathering is over when the build starts or the run ends; else at the last thing written)
            if (c.length > 3 && c[0].equals("E") && (c[3].contains("; building") || c[3].contains("FAIL ") || c[3].contains("END "))) break;
            if (c.length > 1 && c[1].matches("\\d+")) end = Long.parseLong(c[1]);
            if (c[0].equals("H") && goal.isEmpty()) {
                Matcher g = GOAL.matcher(line);
                if (g.find()) for (Matcher m = PAIR.matcher(g.group(1)); m.find(); ) goal.put(id(m.group(1)), Integer.parseInt(m.group(2)));
            } else if (c[0].equals("I")) {
                Map<String, Integer> have = new LinkedHashMap<>();
                for (int i = 2; i < c.length; i++) for (String s : c[i].split(" ")) {
                    int k = s.lastIndexOf(':');
                    if (k > 0) have.merge(id(s.substring(0, k)), Integer.parseInt(s.substring(k + 1)), Integer::sum);
                }
                inv.put(Long.parseLong(c[1]), have);
            } else if (c[0].equals("E") && c.length > 3 && c[2].equals("mcbc")) {
                Matcher m = ROUND.matcher(c[3]);
                if (m.find()) rounds.add(new Round(Integer.parseInt(m.group(1)), Long.parseLong(c[1]), m.group(2)));
            }
        }
        Planner p = b.planner();
        Progress near = new Progress(), bare = new Progress();
        SmallSteps slow = new SmallSteps();
        int small = 0;
        String of = "";
        int first = 0, reports = 0, bareFirst = 0;
        String step = "";
        for (Round r : rounds) {
            // (the inventory is looked at every 5 ticks: what a round begins with may be written up to 5 ticks later)
            Map<String, Integer> have = inv.floorEntry(r.tick + 5).getValue();
            if (near.round(Progress.left(p, goal, have, Map.of()))) { reports++; if (first == 0) { first = r.n; step = r.step; } }
            String s = slow.round(p.plan(goal, have, Map.of(), Set.of(Planner.TABLE, Planner.FURNACE), null));
            if (s != null && small == 0) { small = r.n; of = s; }
            if (bare.round(Progress.left(p.plan(goal, have, Map.of(), Set.of(), null))) && bareFirst == 0) bareFirst = r.n;
        }
        return new Result(rounds.size(), first, reports, step, bareFirst, small, of, standstill(p, goal, inv, start, end));
    }

    /** The second of the run at which {@link Standstill}, asked every 10 s, first said something; 0: never. */
    private static long standstill(Planner p, Map<String, Integer> goal, TreeMap<Long, Map<String, Integer>> inv, long start, long end) {
        Standstill s = new Standstill();
        Map<String, Integer> last = null;
        double left = 0;
        for (long t = start; start >= 0 && t <= end; t += 200) {
            Map<String, Integer> have = inv.floorEntry(t).getValue();
            if (have != last) { left = Progress.left(p, goal, have, Map.of()); last = have; }
            if (s.seen(left, t * 50)) return (t - start) / 20;
        }
        return 0;
    }

    private static String id(String s) { return s.startsWith("minecraft:") ? s.substring(10) : s; }
}
