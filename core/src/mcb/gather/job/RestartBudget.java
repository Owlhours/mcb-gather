package mcb.gather.job;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Whether a job may be started again by itself. An endless "resume, fail at the same place, resume" ends here: so many tries
 * without progress, then another way, then stop.
 *
 * <p>Progress is less missing at a stage than ever before, or a stage reached for the first time. Less than at the last try
 * would not do: a bot that loses its load every time and gathers it again gets ahead every time and never anywhere.
 * When more is missing than before, something was lost (somebody took the build down, a chest was emptied): the comparing
 * starts again from there, but only so many times.
 *
 * <p>A death does not use up a try. It has its own limit, for the whole job.
 *
 * <p>"Missing" is the caller's number, counted from the world: at every stage what the whole job still lacks there (while
 * hauling: what is not at the site yet, not the load carried). -1: not known, the site is not loaded.
 */
public final class RestartBudget {
    public enum Decision { TRY, OTHER_WAY, STOP }

    /** Without progress {@code tries} (the first one included), then {@code otherWays}; on after {@code deaths} deaths, not after the
     *  next; {@code losses}: how often the comparing may start again. No tries and no other ways: never by itself. */
    public record Limits(int tries, int otherWays, int deaths, int losses) {
        /** The player's: alone after a crash, a disconnect or damage survived, and after up to three deaths. */
        public static final Limits DEFAULT = new Limits(3, 1, 3, 3);

        public Limits {
            if (tries < 0 || otherWays < 0 || deaths < 0 || losses < 0) throw new IllegalArgumentException("limits below 0");
        }
    }

    /** Since the last progress. */
    int tries;
    /** In the whole job. */
    int deaths, losses;
    /** The least ever missing, by stage; -1: never known. */
    final Map<String, Long> lowest = new LinkedHashMap<>();

    /** The running job comes to {@code stage}: not another try, but progress counts. */
    void enter(String stage, long missing) {
        if (progress(stage, missing)) tries = 1;
    }

    /** Asks for another try at {@code stage}, and counts it unless the answer is STOP. */
    Decision restart(String stage, boolean died, long missing, Limits limits) {
        if (died) {
            if (deaths >= limits.deaths) return Decision.STOP;
            deaths++;
            if (progress(stage, missing)) tries = 1;
            else if (missing >= 0) lowest.put(stage, missing);   // (what it carried is gone: that is no loss of the other kind)
            return limits.tries + limits.otherWays == 0 ? Decision.STOP : Decision.TRY;
        }
        long low = lowest.getOrDefault(stage, -1L);
        if (progress(stage, missing)) tries = 0;
        else if (low >= 0 && missing > low && losses < limits.losses) {
            losses++;
            lowest.put(stage, missing);
        }
        if (tries >= limits.tries + limits.otherWays) return Decision.STOP;
        return ++tries <= limits.tries ? Decision.TRY : Decision.OTHER_WAY;
    }

    private boolean progress(String stage, long missing) {
        Long low = lowest.get(stage);
        if (low == null || low < 0 && missing >= 0 || missing >= 0 && missing < low) lowest.put(stage, missing);
        return low == null || low >= 0 && missing >= 0 && missing < low;
    }

    // ------------------------------------------------------------------------------------------------- in the job file

    static RestartBudget of(RecordFile t) {
        RestartBudget b = new RestartBudget();
        RecordFile.Line l = t.line("budget");
        if (l == null) throw new IllegalArgumentException("no line 'budget'");
        b.tries = Integer.parseInt(l.f[1]);
        b.deaths = Integer.parseInt(l.f[2]);
        b.losses = Integer.parseInt(l.f[3]);
        for (RecordFile.Line m : t.lines) if (m.is("lowest")) b.lowest.put(m.f[1], Long.parseLong(m.f[2]));
        return b;
    }

    void to(RecordFile t) {
        t.set("budget", "" + tries, "" + deaths, "" + losses);
        for (var e : lowest.entrySet()) {
            RecordFile.Line there = null;
            for (RecordFile.Line l : t.lines) if (l.is("lowest") && l.f[1].equals(e.getKey())) there = l;
            String[] v = {"lowest", e.getKey(), "" + e.getValue()};
            if (there == null) t.lines.add(new RecordFile.Line(v)); else there.set(v);
        }
    }
}
