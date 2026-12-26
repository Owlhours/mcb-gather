package mcb.gather;

import static java.util.Map.entry;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * The client's classes need Minecraft, so this reads their source (tools/test.sh runs in the repository's root): in the
 * files a gathering run is made of, every use of the wall clock is one listed here. A rule that decides what the bot
 * does belongs on the game clock ({@link mcb.game.GameTimers}, {@link GameTimers}, mcbc.GameTime), or it lasts 5 times as long at /tick rate 100.
 */
class WallClockUseTest {
    static final Path SRC = Path.of("adapter/client/src/mcbc");
    static final Pattern WALL = Pattern.compile("currentTimeMillis|nanoTime|Instant\\.now|getMillis|Thread\\.sleep");
    /** File -> what a line that uses the wall clock must contain. */
    static final Map<String, List<String>> MEANT = Map.ofEntries(
        entry("Driver.java", List.of()),
        entry("GameTime.java", List.of()),
        entry("Safety.java", List.of()),
        entry("gather/Storage.java", List.of()),
        entry("gather/Chests.java", List.of()),
        entry("gather/SeedMap.java", List.of()),
        entry("gather/GatherBaritone.java", List.of()),
        // the search's budget of chunk loading, and its log line
        entry("gather/TreeScan.java", List.of("nanoTime() - started > 60_000_000_000L", "final long started", "treescan: {} chunks")),
        // reported durations and log times
        entry("gather/GatherRun.java", List.of("startMs = System", "buildStartMs = System", "endMs = System", "- startMs) / 1000.0", "\"gatherMs\"", "\"totalMs\"", "gathered in", "atMs = System",   // (compared with SupplyStock.Seen.atMs only: when a person last saw the contents)
            "scanTooLong(", "scanAt = System", "GameTimers.scanCredit(")),   // (the search's budget is wall time)
        entry("Job.java", List.of("startMs = System", "endMs = System", "long wall = ", "trace.println",   // reports
            "System.nanoTime()", "setLastMs",        // the bot's thinking time in one tick
            "long t0 = System", "- t0 > 200")),      // askFor: until the game thread has taken the pause
        // the own walker and miner, the guard, the storage plans: ticks and game time only, but for how long a route took in a log line
        entry("gather/OwnWalk.java", List.of("long t0 = System", "[ownwalk] from {}")),
        entry("gather/OwnMine.java", List.of("long t0 = System", "String took = ")),
        entry("gather/OwnModes.java", List.of()),
        entry("gather/GatherWalk.java", List.of()),
        entry("gather/GatherMine.java", List.of()),
        entry("gather/GatherRules.java", List.of()),
        entry("gather/BaseGuard.java", List.of()),
        entry("gather/BlockDrops.java", List.of()),
        entry("gather/AimFree.java", List.of()),
        // the plan shown waits 60 s for a person to confirm it
        entry("GatherBridge.java", List.of("- pendMs < 60_000", "pendMs = System")),
        // the bot's thinking time; waits for the server's answer (a screen to open, a prediction)
        entry("LocalClient.java", List.of("turnStart", "waitStart", "long t0 = System", "- t0 < 3000")),
        // waits for a screen to open; how often the server's thread is asked; when a person last saw the contents
        entry("SupplyStock.java", List.of("clickedMs", "lastServerRead", "new Seen(")));

    @Test void rulesAreNotOnTheWallClock() throws Exception {
        List<String> other = new ArrayList<>();
        for (var e : MEANT.entrySet()) {
            int n = 0;
            for (String line : Files.readAllLines(SRC.resolve(e.getKey()))) {
                n++;
                if (WALL.matcher(line).find() && e.getValue().stream().noneMatch(line::contains)) other.add(e.getKey() + ":" + n + " " + line.trim());
            }
        }
        assertEquals(List.of(), other);
    }

    /** The body of the first method of this name in a file, white space folded. */
    static String body(String file, String method) throws Exception {
        String s = Files.readString(SRC.resolve(file)).replaceAll("\\s+", " ");
        int i = s.indexOf(" " + method + "(");
        assertTrue(i >= 0, method);
        i = s.indexOf('{', i);
        int j = i, open = 0;
        do { char c = s.charAt(j++); open += c == '{' ? 1 : c == '}' ? -1 : 0; } while (open > 0);
        return s.substring(i, j);
    }

    static void has(String body, String code) { assertTrue(body.contains(code), code + " in " + body); }

    @Test void theGameClockTicksFirst() throws Exception {
        assertTrue(body("Driver.java", "preTick").startsWith("{ GameTime.tick(mc); "));
        // the clicks of a gathering run's care survive the tick of a paused build
        has(body("Driver.java", "preTick"), "if (Hooks.hands() == null) { clicks = null; attackHeld = false; }");
    }

    @Test void theGameClockCountsTicksInStepModeInSingleplayer() throws Exception {
        has(Files.readString(SRC.resolve("GatherMod.java")), "STEP = StepOpts.stepMode(System.getProperty(\"mcbc.clientRate\"), System.getenv(\"MCBC_CLIENT_RATE\"));");
        has(body("GatherMod.java", "hooks"), "GameTime.byTicks = mc -> STEP && mc.getSingleplayerServer() != null;");
        has(Files.readString(SRC.resolve("GameTime.java")), "byTicks = mc -> false;");
        assertEquals("{ CLOCK.tick(byTicks.test(mc), mc.isPaused()); }", body("GameTime.java", "tick"));
    }

    @Test void theDriverPacesItsBreaks() throws Exception {
        has(body("Driver.java", "keybinds"), "if (!PACE.mayStart()) body.breakHolds++; else if (hitMatches(mc, f)) instant = acc.mcbc$startAttack();");
        has(body("Driver.java", "breakStarted"), "PACE.started(dmg <= 0 ? Long.MAX_VALUE / 4 : (long) (Math.ceil(1.0 / dmg) * 50));");
        has(body("Driver.java", "holdBreak"), "if (next >= 1.0f && !PACE.mayFinish()) { j.client.breakHolds++; return true; } return false; }");
        has(body("Driver.java", "holdBreak"), "if (!PACE.mayStart()) { j.client.breakHolds++; return true; } return false; }");
        assertTrue(body("Driver.java", "destroyed").startsWith("{ PACE.ended(); "));
    }

    @Test void aLaterTreeSearchIsChargedItsWallTime() throws Exception {
        String f = "gather/GatherRun.java", scan = body(f, "boolean locateStep");
        has(scan, "note(\" tree scan took too long\"); lastGain += scanCredit(); scans = 99;");
        has(scan, "return true; } lastGain += scanCredit(); try { trunks = treeQ.join(); }");
        has(body(f, "boolean startLocate"), "scanAt = System.nanoTime(); scanGame = mcbc.GameTime.ms();");
        assertEquals("{ return scans == 1 ? 0 : mcb.gather.GameTimers.scanCredit(scanWait, mcbc.GameTime.ms() - scanGame, System.nanoTime() - scanAt); }", body(f, "int scanCredit"));
    }

    /** Baritone's 250 ms wait for a drop (MineProcess) runs on the game clock in step mode, and only there. */
    @Test void baritonesDropWaitIsOnTheGameClock() throws Exception {
        String s = AnswerSitesTest.code("adapter/client/src/mcbc/mixin/MineClockMixin.java");
        has(s, "@Pseudo @Mixin(targets = \"baritone.process.MineProcess\", remap = false, priority = 1)");
        has(s, "@Redirect(method = \"*\", at = @At(value = \"INVOKE\", target = \"Ljava/lang/System;currentTimeMillis()J\", remap = false), require = 0) private static long");
        has(s, "return mcbc.ClientRate.LOCK ? mcbc.GameTime.ms() : System.currentTimeMillis();");
        has(Files.readString(Path.of("adapter/client/resources/mcb-gather.mixins.json")), "\"MineClockMixin\"");
    }

    /** Baritone's rule on the game clock: the deadline is set anew each tick the block still stands, and passed when it
     *  lies before now. The same number of ticks at full speed, at 1x pace, and when one turns into the other. */
    @Test void theDropWaitTakesAsManyTicksHeldOrNot() {
        for (int held : new int[] {0, 1, 3, 9}) {
            long[] wall = {1_000_000};
            mcb.game.GameClock c = new mcb.game.GameClock(() -> wall[0]);
            c.tick(true, false);
            long until = c.ms() + 250;
            int n = 0;
            do { wall[0] += n < held ? 50 : 10; c.tick(true, false); n++; } while (!(until < c.ms()));
            assertEquals(6, n, "held " + held);   // (the 6th tick finds it over: 5 ticks of waiting)
        }
    }

    /** Step mode slows down for a missing chunk near the player, after the searches and for five minutes at most. */
    @Test void stepHoldWaitsForChunks() throws Exception {
        String s = AnswerSitesTest.code("adapter/client/src/mcbc/StepHold.java");
        has(s, "CHUNKS = ON && !\"nochunks\".equals(System.getProperty(\"mcbc.stepHold\"));");
        has(s, "CHUNKS_MS = 300_000;");
        has(s, "WAITS = new StepWaits(SEARCH_MS, SCAN_MS, CHUNKS_MS);");
        has(s, "static boolean skip() { return ON && WAITS.skip(search(), StepHold::standing, CHUNKS && gap(), now()); }");
        has(s, "return StepPace.gap(mc.level.getChunkSource()::hasChunk, at.x(), at.z(), StepPace.near(mc.options.getEffectiveRenderDistance()));");
    }

    /** What the client waits for ends with its world, joined or left, and with its run (the rules: StepWaitsTest). */
    @Test void stepHoldStartsAnewWithEachWorldAndRun() throws Exception {
        String h = AnswerSitesTest.code("adapter/client/src/mcbc/StepHold.java"), c = AnswerSitesTest.code("adapter/client/src/mcbc/ClientRate.java");
        has(h, "static void newWorld() { if (!ON) return; look = true; WAITS.newWorld(search()); }");
        has(h, "static void newRun() { WAITS.newRun(); }");
        has(c, "if (s == null || mc.level == null) { left(); return false; }");
        has(c, "if (s != srv) { CLOCK.join(s.getTickCount()); StepHold.newWorld(); srv = s; }");
        has(c, "private static void left() { if (srv == null) return; log(\"left\"); srv = null; StepHold.newWorld(); }");
        assertEquals(2, c.split("srv = null;", -1).length, "every way out of a world goes through left()");   // (one place)
        has(c, "log(\"before\"); StepHold.newRun();");
    }
}
