package mcb.gather.job;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import mcb.gather.job.JobRecord.Stage;
import mcb.gather.job.RestartBudget.Decision;
import mcb.gather.job.RestartBudget.Limits;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class JobRecordTest {
    static final String WORLD = "singleplayer:new world", OVER = "minecraft:overworld";
    Schematic house;
    @TempDir Path dir;

    @BeforeEach void theFile() throws IOException {
        Path f = Files.createDirectories(dir.resolve("his")).resolve("Oak House.schem");
        Files.writeString(f, "test");
        house = Schematic.keep(f, dir);
    }

    JobRecord job(String id, String world, String player, long now) throws IOException {
        return JobRecord.create(dir, id, player, world, OVER, "0.9.10", house, 120, 64, -340, Map.of("minecraft:diamond_pickaxe", 1, "minecraft:bread", 12), Stage.GATHER, 311, now);
    }

    Path file(String id) { return dir.resolve("job-" + id + ".tsv"); }

    JobRecord load(String id) throws IOException {
        JobRecord.Loaded l = JobRecord.load(file(id));
        assertEquals(RecordStatus.OK, l.status(), l.why());
        return l.job();
    }

    @Test void roundTrip() throws IOException {
        JobRecord a = JobRecord.create(dir, "a", "Builder1", "singleplayer:tab\there\\n", OVER, "0.9.10", new Schematic("Haus\n\"é\".schem", "9f86", "9f86.schem"),
            -5, -60, 7, Map.of("minecraft:bread", 12), Stage.SURVEY, -1, 1000);
        a.stage(Stage.BUILD, 40, 2000);
        JobRecord.Temp dirt = new JobRecord.Temp(OVER, 1, 2, -3, "minecraft:dirt"), nether = new JobRecord.Temp("minecraft:the_nether", 1, 2, -3, "minecraft:netherrack");
        a.temps(List.of(dirt, nether, new JobRecord.Temp(OVER, 4, 4, 4, "minecraft:dirt")), List.of(), 3000);
        a.temps(List.of(), List.of(new JobRecord.Temp(OVER, 4, 4, 4, "minecraft:dirt")), 3000);
        JobRecord b = load("a");
        assertEquals("a", b.id());
        assertEquals(1, b.part());
        assertEquals("Builder1", b.player());
        assertEquals("singleplayer:tab\there\\n", b.world());
        assertEquals(OVER, b.dimension());
        assertEquals("0.9.10", b.mod());
        assertEquals(new Schematic("Haus\n\"é\".schem", "9f86", "9f86.schem"), b.schematic());
        assertArrayEquals(new int[] {-5, -60, 7}, b.origin());
        assertEquals(Stage.BUILD, b.stage());
        assertEquals(Map.of("minecraft:bread", 12), b.playerItems());
        assertEquals(List.of(dirt, nether), b.temps(), "the block at 4 4 4 was taken away; the same coordinates in the Nether are another block");
        assertEquals(3000, b.saved());
    }

    @Test void aStoredVersion1FileLoads() throws IOException {
        JobRecord.Loaded l = JobRecord.load(Path.of("core/test/mcb/gather/job/job-v1.tsv"));
        assertEquals(RecordStatus.OK, l.status(), l.why());
        JobRecord j = l.job();
        assertEquals("3f0c9a52", j.id());
        assertEquals(2, j.part());
        assertEquals("Oak House.schem", j.schematic().name());
        assertEquals(Stage.GATHER, j.stage());
        assertEquals(Map.of("minecraft:diamond_pickaxe", 1), j.playerItems());
        assertEquals(1, j.temps().size());
        assertArrayEquals(new int[] {120, 64, -340}, j.origin());
    }

    @Test void aHalfWrittenFileIsNotTakenForAJob() throws IOException {
        job("a", WORLD, "Builder1", 1000);
        String whole = Files.readString(file("a"));
        for (int n = 0; n < whole.length() - 1; n++) {   // (only the last line break may be missing)
            Files.writeString(file("a"), whole.substring(0, n));
            JobRecord.Loaded l = JobRecord.load(file("a"));
            assertEquals(RecordStatus.DAMAGED, l.status(), "cut after " + n + " of " + whole.length());
            assertNull(l.job());
        }
        assertEquals(1, JobRecord.open(dir, WORLD, "Builder1").unusable().size(), "the player hears about it");
    }

    @Test void aDamagedFileIsSetAsideNotOverwritten() throws IOException {
        JobRecord a = job("a", WORLD, "Builder1", 1000);
        Files.writeString(file("a"), "mcb-job\t1\nid\ta\nsomething the pl");
        a.stage(Stage.BUILD, 5, 2000);
        assertEquals(Stage.BUILD, load("a").stage());
        assertEquals("mcb-job\t1\nid\ta\nsomething the pl", Files.readString(dir.resolve("job-a.tsv.damaged-1")));
        assertTrue(Files.readString(file("a")).contains("job-a.tsv.damaged-1"), "the new file says so");
        assertEquals("Builder1", load("a").player(), "the running job remembers the rest");
    }

    @Test void whatThisVersionDoesNotKnowIsKept() throws IOException {
        job("a", WORLD, "Builder1", 1000);
        String t = Files.readString(file("a")).replace("stage\tgather\n", "stage\tgather\tsince=900\nhorse\tBella\t\\q\n# by hand\n").replace("lowest\tgather\t311\n", "lowest\tgather\t311\tnew\\s\n");
        Files.writeString(file("a"), t);
        load("a").stage(Stage.BUILD, 9, 2000);
        load("a").stage(Stage.GATHER, 300, 3000);
        String now = Files.readString(file("a"));
        assertTrue(now.contains("\nstage\tgather\tsince=900\nhorse\tBella\t\\q\n# by hand\n"), now);
        assertTrue(now.contains("\nlowest\tgather\t300\tnew\\s\n"), now);
    }

    @Test void aNewerFileIsReadNotWritten() throws IOException {
        job("a", WORLD, "Builder1", 1000);
        String t = Files.readString(file("a")).replace("mcb-job\t1\n", "mcb-job\t2\n");
        Files.writeString(file("a"), t);
        JobRecord.Loaded l = JobRecord.load(file("a"));
        assertEquals(RecordStatus.NEWER, l.status());
        assertFalse(l.job().writable());
        assertThrows(NewerVersionException.class, () -> l.job().stage(Stage.BUILD, 1, 2000));
        assertThrows(NewerVersionException.class, () -> l.job().restart("0.9.10", false, 1, Limits.DEFAULT, 2000));
        assertEquals(t, Files.readString(file("a")));
    }

    @Test void aRestartLeavesThePlayersListAlone() throws IOException {
        job("a", WORLD, "Builder1", 1000);
        // (the inventory now also holds 200 logs of the job's: there is no way to hand them in)
        JobRecord b = load("a");
        assertEquals(Decision.TRY, b.restart("0.9.11", false, 100, Limits.DEFAULT, 2000));
        JobRecord c = load("a");
        assertEquals(Map.of("minecraft:diamond_pickaxe", 1, "minecraft:bread", 12), c.playerItems());
        assertEquals(2, c.part());
        assertEquals("0.9.11", c.mod());
        assertThrows(IOException.class, () -> job("a", WORLD, "Builder1", 3000), "the same job is not begun twice");
    }

    @Test void namesNotNumbers() {
        assertThrows(IllegalArgumentException.class, () -> new JobRecord.Temp(OVER, 1, 2, 3, "10"));
        assertThrows(IllegalArgumentException.class, () -> JobRecord.create(dir, "n", "B", WORLD, OVER, "1", house, 0, 0, 0, Map.of("873", 1), Stage.GATHER, 1, 1));
        assertFalse(Files.exists(file("n")));
    }

    @Test void onlyThisPlayersOpenJobsInThisWorld() throws IOException {
        job("done", WORLD, "Builder1", 100).stage(Stage.DONE, 0, 7000);
        job("stopped", WORLD, "Builder1", 100).stage(Stage.STOPPED, 9, 7000);
        job("old", WORLD, "Builder1", 1000);
        job("new", WORLD, "Builder1", 5000);
        job("other-world", "multiplayer:example.org:25565", "Builder1", 6000);
        job("partner", WORLD, "Builder2", 6000);
        List<JobRecord> open = JobRecord.open(dir, WORLD, "Builder1").jobs();
        assertEquals(Set.of("new", "old"), Set.copyOf(open.stream().map(JobRecord::id).toList()));
        for (JobRecord j : open) assertEquals(j.id().equals("old"), j.waits(), "only the newest goes on by itself");
        assertEquals(Decision.STOP, restart("old", 5, 8000));
    }

    /** The player hears about a file that gives no job, and the others are still found. */
    @Test void oneUnusableFileDoesNotHideTheOthers() throws IOException {
        job("a", WORLD, "Builder1", 1000);
        Files.createDirectory(dir.resolve("job-b.tsv"));   // (reading it fails)
        Files.writeString(dir.resolve("job-c.tsv"), "mcb-job\t1\nid\tc\nend\n");
        JobRecord.Open o = JobRecord.open(dir, WORLD, "Builder1");
        assertEquals(1, o.jobs().size());
        assertEquals(2, o.unusable().size(), o.unusable().toString());
        Files.writeString(dir.resolve(house.copy()), "");   // (as after a power cut)
        o = JobRecord.open(dir, WORLD, "Builder1");
        assertEquals(0, o.jobs().size());
        assertEquals(3, o.unusable().size(), "without its schematic the job can't go on");
    }

    @Test void whatWaitsIsListedBehindWhatGoesOn() throws IOException {
        job("old", WORLD, "Builder1", 1000);
        job("new", WORLD, "Builder1", 2000);
        load("old").ownerQuits(9000);
        assertEquals(List.of("new", "old"), JobRecord.open(dir, WORLD, "Builder1").jobs().stream().map(JobRecord::id).toList(), "though the old one was saved last");
    }

    @Test void anOldJobThatCantBeWrittenDoesNotStopANewOne() throws IOException {
        job("old", WORLD, "Builder1", 1000);
        Files.writeString(file("old"), Files.readString(file("old")).replace("mcb-job\t1\n", "mcb-job\t2\n"));
        job("new", WORLD, "Builder1", 2000);
        assertEquals(Stage.GATHER, load("new").stage());
        job("new2", WORLD, "Builder1", 3000);
        assertThrows(IOException.class, () -> job("new2", WORLD, "Builder1", 3000));
        assertFalse(load("new2").waits(), "a refused start changes nothing");
    }

    /** Stopped or left through another object, then the file is damaged, and the running job writes. */
    @Test void anEndInADamagedFileStillCounts() throws IOException {
        for (String end : List.of("stage\tstopped", "stage\tdone", "quit\t5", "gave-up\t5")) {
            Files.deleteIfExists(file("a"));
            JobRecord running = job("a", WORLD, "Builder1", 1000);
            String t = Files.readString(file("a"));
            Files.writeString(file("a"), (end.startsWith("stage") ? t.replace("stage\tgather", end) : t.replace("end\n", end + "\nend\n")).replace("end\n", "cut of"));
            running.temps(List.of(), List.of(), 2000);
            assertEquals(Decision.STOP, running.restart("0.9.10", false, 5, Limits.DEFAULT, 3000), end);
            JobRecord after = JobRecord.load(file("a")).job();   // (a job that is over is not written again: still damaged)
            assertEquals(end.startsWith("stage"), after == null, end);
            assertTrue(after == null || after.waits(), end);
        }
    }

    @Test void aSlipInALineUnderTheRunningJobIsRepaired() throws IOException {
        for (String[] slip : new String[][] {{"stage\tgather", "stage\tgathre"}, {"stage\tgather\n", ""}, {"part\t1", "part\tone"}, {"end\n", "player-left\tminecraft:stone\t3\nend\n"}}) {
            Files.deleteIfExists(file("a"));
            JobRecord running = job("a", WORLD, "Builder1", 1000);
            Files.writeString(file("a"), Files.readString(file("a")).replace(slip[0], slip[1]));
            assertEquals(RecordStatus.DAMAGED, JobRecord.load(file("a")).status(), slip[1]);
            assertTrue(running.stage(Stage.STOPPED, 5, 2000), slip[1]);
            assertEquals(Stage.STOPPED, load("a").stage(), slip[1]);
        }
    }

    /** The write fails while the file there is damaged: the running object has not changed either. */
    @Test void aFailedRepairChangesNothing() throws IOException {
        JobRecord a = job("a", WORLD, "Builder1", 1000);
        Files.writeString(file("a"), "rubbish");
        Files.createDirectory(dir.resolve("job-a.tsv.tmp"));
        assertThrows(IOException.class, () -> a.stage(Stage.STOPPED, 5, 2000));
        assertEquals(Stage.GATHER, a.stage());
    }

    @Test void aCopyNameThatIsNoPathIsUnusable() throws IOException {
        job("a", WORLD, "Builder1", 1000);
        Files.writeString(file("a"), Files.readString(file("a")).replace(house.copy(), "a\0b"));
        assertEquals(1, JobRecord.open(dir, WORLD, "Builder1").unusable().size());
    }

    /** /mcbc stop reaches the job through another object than the running one. */
    @Test void aStopOrQuitSaidElsewhereIsNotWrittenAway() throws IOException {
        JobRecord running = job("a", WORLD, "Builder1", 1000);
        load("a").ownerQuits(2000);
        running.temps(List.of(new JobRecord.Temp(OVER, 1, 2, 3, "minecraft:dirt")), List.of(), 3000);
        assertTrue(load("a").waits());
        assertEquals(1, load("a").temps().size());
        load("a").stage(Stage.STOPPED, 5, 4000);
        assertFalse(running.stage(Stage.BUILD, 5, 5000));
        running.temps(List.of(), List.of(), 5000);
        assertEquals(Stage.STOPPED, load("a").stage());
        assertEquals(Stage.STOPPED, running.stage(), "and the running one knows it now");
    }

    /** Paused, a crash: it waits as after a quit. Resumed, a crash: it goes on, however many there were before the pause. */
    @Test void aCrashDuringAPauseWaitsForTheOwner() throws IOException {
        JobRecord running = job("a", WORLD, "Builder1", 1000);
        for (int i = 0; i < 3; i++) restart("a", 311, 2000 + i);
        running.ownerQuits(3000);
        running.temps(List.of(), List.of(), 3500);   // (what is saved during the pause does not end it)
        assertTrue(load("a").waits());
        assertEquals(Decision.STOP, restart("a", 311, 4000));
        assertTrue(running.ownerGoesOn("0.9.10", 311, 5000));
        assertFalse(load("a").waits());
        assertEquals(Decision.TRY, restart("a", 311, 6000));
    }

    /** A death counted, a block and a note written while another object has the job: all still there after its next change. */
    @Test void whatWasWrittenElsewhereStays() throws IOException {
        JobRecord running = job("a", WORLD, "Builder1", 1000);
        death("a", 311, 2000);
        load("a").temps(List.of(new JobRecord.Temp(OVER, 1, 2, 3, "minecraft:dirt")), List.of(), 2000);
        Files.writeString(file("a"), Files.readString(file("a")).replace("end\n", "# by hand\nend\n"));
        running.stage(Stage.BUILD, 100, 3000);
        assertEquals(1, load("a").deaths());
        assertEquals(1, load("a").temps().size());
        assertTrue(Files.readString(file("a")).contains("\n# by hand\n"));
    }

    @Test void whatCouldNotBeSavedDidNotHappenAndCanBeSaidAgain() throws IOException {
        JobRecord a = job("a", WORLD, "Builder1", 1000);
        Path tmp = Files.createDirectory(dir.resolve("job-a.tsv.tmp"));   // (nothing can be written)
        assertThrows(IOException.class, () -> a.stage(Stage.STOPPED, 5, 2000));
        assertEquals(Stage.GATHER, a.stage());
        assertThrows(IOException.class, () -> a.restart("0.9.10", false, 5, Limits.DEFAULT, 2000));
        Files.delete(tmp);
        assertTrue(a.stage(Stage.STOPPED, 5, 3000));
        assertEquals(Stage.STOPPED, load("a").stage());
    }

    @Test void theFirstEndCounts() throws IOException {
        JobRecord a = job("a", WORLD, "Builder1", 1000);
        assertTrue(a.stage(Stage.DONE, 0, 2000));
        assertFalse(a.stage(Stage.DONE, 0, 3000), "said by the build and by the gathering run");
        assertFalse(a.stage(Stage.STOPPED, 0, 3000));
        a.ownerQuits(3000);
        assertEquals(Stage.DONE, load("a").stage());
        assertEquals(2000, load("a").saved());
    }

    // ----------------------------------------------------------------------------------------------- the budget

    /** The client dies right after each answer: a new object reads the file every time. */
    Decision restart(String id, long missing, long now) throws IOException { return load(id).restart("0.9.10", false, missing, Limits.DEFAULT, now); }
    Decision death(String id, long missing, long now) throws IOException { return load(id).restart("0.9.10", true, missing, Limits.DEFAULT, now); }

    @Test void threeTriesAnotherWayThenStopAlsoWhenItCrashes() throws IOException {
        job("a", WORLD, "Builder1", 1000);   // the first try
        assertEquals(Decision.TRY, restart("a", 311, 2000));
        assertEquals(Decision.TRY, restart("a", 311, 3000));
        assertEquals(Decision.OTHER_WAY, restart("a", 311, 4000));
        assertFalse(load("a").waits());
        assertEquals(Decision.STOP, restart("a", 311, 5000));
        assertTrue(load("a").waits());
        assertEquals(Decision.STOP, restart("a", 300, 6000), "somebody added a few: still the player's to say");
        assertEquals(4, load("a").part(), "a refused restart is no part");
    }

    @Test void progressStartsTheCountAgain() throws IOException {
        job("a", WORLD, "Builder1", 1000);
        for (int i = 0; i < 2; i++) restart("a", 311, 2000);
        assertEquals(Decision.OTHER_WAY, restart("a", 311, 3000));
        assertEquals(Decision.TRY, restart("a", 300, 4000));
        assertEquals(Decision.TRY, restart("a", 300, 5000));
        assertEquals(Decision.TRY, restart("a", 300, 6000));
        assertEquals(Decision.OTHER_WAY, restart("a", 300, 7000));
        assertEquals(Decision.STOP, restart("a", 300, 8000));
    }

    /** One crash in each of eight hauls, and every haul brings something: progress at one stage counts at all. */
    @Test void aJobThatGetsOnIsNotRefused() throws IOException {
        job("a", WORLD, "Builder1", 1000);
        for (int left = 300; left > 0; left -= 40) {
            load("a").stage(Stage.GATHER, left, 2000);
            load("a").stage(Stage.HAUL, 64, 2000);   // (even with the load for "missing")
            assertEquals(Decision.TRY, restart("a", 64, 2000), left + " missing");
        }
    }

    /** It loses its load, gathers it again and loses it again: less is missing than at the last try, never less than ever. */
    @Test void gettingBackWhatWasLostIsNoProgress() throws IOException {
        job("a", WORLD, "Builder1", 1000);
        Decision d = null;
        int n = 0;
        while (d != Decision.STOP && n < 100) d = restart("a", n++ % 2 == 0 ? 400 : 350, 2000);
        assertTrue(n < 15, n + " restarts");
    }

    /** From the building back to the gathering and so on, with nothing gained. */
    @Test void goingBackAndForthBetweenStagesEnds() throws IOException {
        job("a", WORLD, "Builder1", 1000);
        int n = 0;
        while (n < 100) {
            JobRecord j = load("a");
            if (j.restart("0.9.10", false, 50, Limits.DEFAULT, 2000) == Decision.STOP) break;
            j.stage(j.stage() == Stage.GATHER ? Stage.BUILD : Stage.GATHER, 50, 2000);
            n++;
        }
        assertTrue(n < 10, n + " restarts");
    }

    /** Down to 5 missing, then a person takes the build down: the job gets on from there. */
    @Test void afterALossTheComparingStartsAgain() throws IOException {
        job("a", WORLD, "Builder1", 1000).stage(Stage.BUILD, 5, 1500);
        for (int missing : new int[] {405, 300, 200, 100, 50, 20}) assertEquals(Decision.TRY, restart("a", missing, 2000), missing + " missing");
        for (int i = 0; i < 2; i++) assertEquals(Decision.TRY, restart("a", 20, 3000));
        assertEquals(Decision.OTHER_WAY, restart("a", 20, 3000));
    }

    @Test void whatIsNotKnownIsNoProgress() throws IOException {
        JobRecord.create(dir, "a", "Builder1", WORLD, OVER, "0.9.10", house, 0, 0, 0, Map.of(), Stage.BUILD, -1, 1000);
        restart("a", 500, 2000);
        restart("a", -1, 2000);
        assertEquals(Decision.OTHER_WAY, restart("a", 500, 2000));
        assertEquals(Decision.STOP, restart("a", -1, 2000));
    }

    @Test void theOwnersStopIsFinal() throws IOException {
        JobRecord a = job("a", WORLD, "Builder1", 1000);
        a.stage(Stage.STOPPED, 311, 2000);
        assertEquals(Decision.STOP, restart("a", 5, 3000));
        assertFalse(load("a").ownerGoesOn("0.9.12", 1, 7000));
        assertEquals(Stage.STOPPED, load("a").stage());
        assertEquals(1, load("a").part());
    }

    /** With crashes before and between, at the same place: the deaths have their own limit. */
    @Test void itGoesOnAfterThreeDeathsNotAfterTheFourth() throws IOException {
        job("a", WORLD, "Builder1", 1000);
        for (int i = 0; i < 2; i++) assertEquals(Decision.TRY, restart("a", 311, 2000));
        for (int i = 1; i <= 3; i++) assertEquals(Decision.TRY, death("a", 311, 2000), "death " + i);
        assertEquals(3, load("a").deaths());
        assertEquals(Decision.OTHER_WAY, restart("a", 311, 2500), "the deaths used up no try");
        assertEquals(Decision.STOP, death("a", 90, 3000));
        assertEquals(Decision.STOP, restart("a", 80, 4000), "a restart of the client does not get round it");
        assertEquals(7, load("a").part());
    }

    /** 10 missing, then it dies with its load: 300 missing. From there it gets on. */
    @Test void afterADeathTheComparingStartsAgain() throws IOException {
        job("a", WORLD, "Builder1", 1000).stage(Stage.HAUL, 10, 1500);
        assertEquals(Decision.TRY, death("a", 300, 2000));
        Limits noLosses = new Limits(3, 1, 3, 0);   // (a death is not counted as a loss)
        for (int missing : new int[] {200, 100, 40, 20}) assertEquals(Decision.TRY, load("a").restart("0.9.10", false, missing, noLosses, 3000), missing + " missing");
    }

    @Test void neverByItselfAfterTheOwnerQuit() throws IOException {
        job("a", WORLD, "Builder1", 1000);
        for (int i = 0; i < 3; i++) death("a", 311, 1500);
        load("a").ownerQuits(2000);
        assertEquals(Decision.STOP, restart("a", 5, 3000));
        assertEquals(List.of("a"), JobRecord.open(dir, WORLD, "Builder1").jobs().stream().map(JobRecord::id).toList(), "but it is still there to be offered");
        assertTrue(load("a").ownerGoesOn("0.9.12", 311, 4000));
        JobRecord a = load("a");
        assertFalse(a.waits());
        assertEquals(0, a.deaths());
        assertEquals(5, a.part());
        assertEquals("0.9.12", a.mod());
        assertEquals(Stage.GATHER, a.stage());
        assertEquals(Map.of("minecraft:diamond_pickaxe", 1, "minecraft:bread", 12), a.playerItems());
        assertEquals(Decision.TRY, restart("a", 311, 5000), "a new budget");
        a.ownerGoesOn("0.9.12", 900, 6000);
        for (int missing : new int[] {800, 700, 600, 500}) assertEquals(Decision.TRY, load("a").restart("0.9.12", false, missing, new Limits(3, 1, 3, 0), 7000), "compared with 900, not with 311");
    }

    /** What the job had reached before the player said to go on is forgotten, at the other stages as well. */
    @Test void aNewBudgetAtEveryStage() throws IOException {
        JobRecord a = job("a", WORLD, "Builder1", 1000);
        a.stage(Stage.BUILD, 5, 1500);
        a.stage(Stage.GATHER, 311, 1500);
        a.ownerGoesOn("0.9.12", 311, 2000);
        for (int i = 0; i < 2; i++) assertEquals(Decision.TRY, restart("a", 311, 3000));
        load("a").stage(Stage.BUILD, 5, 4000);
        assertEquals(Decision.TRY, restart("a", 5, 5000), "the building is reached for the first time");
    }

    @Test void theLimitsAreTheCallers() throws IOException {
        assertEquals(Decision.STOP, job("a", WORLD, "Builder1", 1000).restart("0.9.10", false, 311, new Limits(0, 0, 3, 0), 2000), "never by itself");
        assertEquals(Decision.STOP, job("b", WORLD, "Builder1", 1000).restart("0.9.10", true, 311, new Limits(0, 0, 3, 0), 2000));
        assertEquals(Decision.OTHER_WAY, job("c", WORLD, "Builder1", 1000).restart("0.9.10", false, 311, new Limits(1, 1, 0, 0), 2000));
        assertEquals(Decision.STOP, job("d", WORLD, "Builder1", 1000).restart("0.9.10", true, 311, new Limits(3, 1, 0, 0), 2000));
    }

    @Test void theJobKeepsItsOwnCopyOfTheSchematic() throws IOException {
        Path his = dir.resolve("house.schem"), jobs = dir.resolve("jobs");
        Files.writeString(his, "test");
        Schematic s = Schematic.keep(his, jobs);
        assertEquals("9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08", s.sha256());
        Files.writeString(his, "edited");
        assertTrue(s.intact(jobs));
        assertNotEquals(s, Schematic.keep(his, jobs));
        Files.writeString(jobs.resolve(s.copy()), "damaged");
        assertFalse(s.intact(jobs));
    }
}
