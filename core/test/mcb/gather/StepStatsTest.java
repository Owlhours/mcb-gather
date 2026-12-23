package mcb.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

class StepStatsTest {
    /** The harness's pattern: the text after it is split at blanks and '='. */
    static final Pattern LINE = Pattern.compile("\\[mcbc\\] stepclock at=(\\S+) ((?:[a-z0-9_]+=\\S+ ?)+)");
    static final long MS = 1_000_000;

    static Map<String, Long> read(StepStats s, long now) {
        Matcher m = LINE.matcher("[21:00:00] [Server thread/INFO]: [mcbc] stepclock at=end mode=step lead=8 " + s.line(now));
        assertTrue(m.find());
        assertEquals("end", m.group(1));
        Map<String, Long> out = new HashMap<>();
        for (String kv : m.group(2).trim().split(" ")) {
            String[] a = kv.split("=");
            if (!a[0].equals("mode")) out.put(a[0], Long.parseLong(a[1]));
        }
        return out;
    }

    @Test void countsWhatHappened() {
        StepClock c = new StepClock(true, 2, 1000 * MS, 0);
        c.join(100);
        c.frame();
        assertTrue(c.clientTick(100, 10 * MS));
        assertEquals(false, c.clientTick(100, 11 * MS));      // a tick ahead: skipped
        c.frame();
        for (int st = 100; st < 104; st++) assertEquals(false, c.serverSkip(st, 20 * MS));
        assertTrue(c.serverSkip(104, 30 * MS));               // 3 ahead
        assertTrue(c.serverSkip(104, 40 * MS));
        assertTrue(c.clientTick(104, 50 * MS));
        assertTrue(c.clientTick(104, 350 * MS));
        c.frame();
        c.frame();                                            // a frame without ticks
        Map<String, Long> l = read(c.stats(), 400 * MS);
        assertEquals(400, l.get("ms"));
        assertEquals(3, l.get("cticks"));
        assertEquals(1, l.get("cskip"));
        assertEquals(4, l.get("sticks"));
        assertEquals(2, l.get("sskip"));
        assertEquals(1, l.get("swaits"));
        assertEquals(0, l.get("rebase") + l.get("lost") + l.get("runon") + l.get("runon_ticks"));
        assertEquals(3, l.get("slead_max"));                  // the 4th server tick: 3 more than the client's
        assertEquals(1, l.get("clead_max"));
        assertEquals(3, l.get("age_max"));
        assertEquals(3, l.get("behind_max"));
        assertEquals(2, l.get("frames"));
        assertEquals(2, l.get("tpf_max"));
        assertEquals(300, l.get("gap_max"));
        assertEquals(1, l.get("gap250"));
        assertEquals(0, l.get("gap1000"));
    }

    @Test void aServerRunningOnAndTheTicksLost() {
        StepClock c = new StepClock(true, 8, 1000 * MS, 0);
        c.join(0);
        assertTrue(c.clientTick(0, 0));
        int st = 0;
        while (!c.serverSkip(st, 500 * MS)) st++;
        assertEquals(10, st);
        for (int i = 0; i < 40; i++) assertEquals(false, c.serverSkip(st++, 1100 * MS));
        assertTrue(c.clientTick(st, 1500 * MS));
        Map<String, Long> l = read(c.stats(), 1500 * MS);
        assertEquals(1, l.get("runon"));
        assertEquals(40, l.get("runon_ticks"));
        assertEquals(1, l.get("rebase"));
        assertEquals(40, l.get("lost"));                      // 49 behind, moved up to lead + 1 = 9 behind
        assertEquals(1, l.get("gap1000"));
    }

    @Test void percentiles() {
        StepStats.Hist h = new StepStats.Hist(10);
        assertEquals(0, h.pct(.99));
        for (int i = 0; i < 99; i++) h.add(1);
        h.add(500);
        assertEquals(1, h.pct(.99));
        assertEquals(9, h.pct(1));
        assertEquals(9, h.max());
    }
}
