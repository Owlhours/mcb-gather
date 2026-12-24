package mcb.gather.job;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import mcb.gather.job.Place.Box;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class WorldFileTest {
    static final String WORLD = "singleplayer:new world", OVER = "minecraft:overworld", NETHER = "minecraft:the_nether", ME = Place.bot("Builder1"), PARTNER = Place.bot("Builder2");
    @TempDir Path dir;

    static Place chest(String dimension, int x, String owner, String job) { return Place.of(Place.CHEST, dimension, Box.at(x, 64, -338), owner, job, 1000); }

    @Test void roundTrip() throws IOException {
        WorldFile w = new WorldFile(dir, WORLD);
        assertEquals(RecordStatus.MISSING, w.read().status());
        Place farm = Place.of(Place.FARM, OVER, new Box(98, 66, -292, 90, 63, -300), ME, null, 1000).with("gate", "94 64 -300", 2000).with("note", "a=b\tc\\", 2000);
        Place portal = Place.of(Place.PORTAL, OVER, new Box(96, 64, -560, 97, 66, -560), ME, null, 1000).with("to", NETHER + " 12 70 -70", 1000);
        for (Place p : List.of(farm, portal, chest(OVER, 118, Place.PLAYER, null))) assertTrue(w.add(p));
        WorldFile.State s = new WorldFile(dir, WORLD).read();
        assertEquals(RecordStatus.OK, s.status());
        assertEquals(List.of(farm, portal, chest(OVER, 118, Place.PLAYER, null)), s.places());
        assertEquals("a=b\tc\\", s.place(farm.id()).more().get("note"));
        assertTrue(s.closed(OVER, 0).getFirst().box().contains(94, 64, -300), "nothing is dug in the pen");
        assertEquals(List.of(), s.closed(NETHER, 0));
    }

    @Test void aStoredVersion1FileLoads() throws IOException {
        WorldFile w = new WorldFile(dir, WORLD);
        Files.copy(Path.of("core/test/mcb/gather/job/world-v1.tsv"), w.file);
        WorldFile.State s = w.read();
        assertEquals(RecordStatus.OK, s.status());
        assertEquals(3, s.places().size());
        assertEquals("supply", s.places(Place.CHEST, OVER, 0).getFirst().more().get("use"));
        assertEquals("3f0c9a52", s.places(Place.CHEST, OVER, 0).getFirst().job());
        assertNull(s.places(Place.FARM, OVER, 0).getFirst().job());
    }

    @Test void theSamePlaceInTwoWorldsOrDimensionsIsTwoPlaces() throws IOException {
        WorldFile a = new WorldFile(dir, WORLD), b = new WorldFile(dir, "singleplayer:new_world"), c = new WorldFile(dir, "multiplayer:example.org:25565");
        assertTrue(a.add(chest(OVER, 118, ME, "j1")));
        assertTrue(a.add(chest(NETHER, 118, PARTNER, "j2")));
        assertEquals(List.of(), b.read().places());
        assertEquals(List.of(), c.read().places());
        assertEquals(1, a.read().places(Place.CHEST, OVER, 0).size());
        assertEquals(PARTNER, a.read().places(Place.CHEST, NETHER, 0).getFirst().owner());
        Files.copy(a.file, c.file);
        assertThrows(IOException.class, c::read, "a file copied from another world");
    }

    @Test void twoBotsWithOldCopiesLoseNothing() throws IOException {
        WorldFile mine = new WorldFile(dir, WORLD), partners = new WorldFile(dir, WORLD);
        Place furnace = Place.of(Place.FURNACE, OVER, Box.at(1, 64, 1), PARTNER, "j2", 1000);
        partners.add(furnace);
        Place old = mine.read().place(furnace.id());
        partners.add(chest(OVER, 5, PARTNER, "j2"));
        partners.replace(furnace, furnace.with("load", "minecraft:raw_iron 64", 2000));
        assertTrue(mine.add(chest(OVER, 9, ME, "j1")));
        assertFalse(mine.replace(old, old.with("fuel", "minecraft:coal 8", 3000)), "the partner has filled it since");
        assertFalse(mine.remove(old));
        assertFalse(mine.add(chest(OVER, 5, ME, "j1")), "the partner's chest stays his");
        WorldFile.State s = mine.read();
        assertEquals(3, s.places().size());
        assertEquals("minecraft:raw_iron 64", s.place(furnace.id()).more().get("load"));
        assertEquals(PARTNER, s.place(chest(OVER, 5, ME, null).id()).owner());
        assertTrue(mine.remove(s.place(furnace.id())));
        assertFalse(partners.replace(s.place(furnace.id()), furnace), "what is gone does not come back");
    }

    @Test void manyWritersAtOnceLoseNothing() throws Exception {
        AtomicReference<Throwable> bad = new AtomicReference<>();
        List<Thread> all = new ArrayList<>();
        for (int t = 0; t < 4; t++) {
            int n = t;
            all.add(Thread.ofPlatform().start(() -> {
                try { for (int i = 0; i < 10; i++) for (int again = 0; ; again++) {
                    try { if (!new WorldFile(dir, WORLD).add(chest(OVER, 100 * n + i, ME, null))) throw new AssertionError("refused"); break; }
                    catch (IOException e) { if (again > 200) throw e; }   // (busy: try again)
                } }
                catch (Throwable e) { bad.set(e); }
            }));
        }
        for (Thread t : all) t.join();
        assertNull(bad.get());
        assertEquals(40, new WorldFile(dir, WORLD).read().places().size());
    }

    @Test void whatThisVersionDoesNotKnowIsKept() throws IOException {
        WorldFile w = new WorldFile(dir, WORLD);
        w.add(chest(OVER, 1, ME, "j1"));
        String odd = "place\tbeacon@x\tbeacon\tminecraft:overworld\tsomewhere\nmood\tgood\n# by hand\nplace\tcamp@a\tcamp\tminecraft:overworld\t1 2 3\tplayer\t-\t5\tbed=red\n";
        Files.writeString(w.file, Files.readString(w.file).replace("end\n", odd + "end\n"));
        w.add(chest(OVER, 2, ME, "j1"));
        w.endJob("j1", 9000);
        assertEquals("mcb-world\t1\nworld\t" + WORLD + "\n" + odd + "end\n", Files.readString(w.file));
        assertEquals("camp", w.read().places().getFirst().kind());
    }

    /** What an editor on Windows makes of the file, and lines put behind 'end': nothing is lost. */
    @Test void aFileChangedByHand() throws IOException {
        WorldFile w = new WorldFile(dir, WORLD);
        Place box = Place.of(Place.PROTECTED, OVER, new Box(0, 60, 0, 9, 70, 9), Place.PLAYER, null, 1000);
        w.add(box);
        String t = Files.readString(w.file), more = t.replace("end\n", "end\nplace\tcamp@a\tcamp\tminecraft:overworld\t1 2 3\tplayer\t-\t5");
        for (String s : List.of("\uFEFF" + t, t.replace("\n", "\r\n"), t.replace("mcb-world\t1", "mcb-world\t1 "), t + "\n\n", t.substring(0, t.length() - 1))) {
            Files.writeString(w.file, s);
            assertEquals(new WorldFile.State(RecordStatus.OK, List.of(box), List.of(), null), w.read());
        }
        for (String s : List.of(more, t.replace("mcb-world\t1\n", ""), t.substring(t.indexOf("place")), t.replace("mcb-world\t1\n", "my world\n"))) {
            Files.writeString(w.file, s);
            assertEquals(RecordStatus.DAMAGED, w.read().status(), s);
            assertEquals(s.equals(more) ? 2 : 1, w.read().places().size(), s);
            assertTrue(w.add(chest(OVER, 5, ME, null)));
            assertEquals(box, w.read().places().getFirst());
        }
        byte[] ansi = t.replace("end\n", "# H\u00f6hle\nend\n").getBytes(java.nio.charset.StandardCharsets.ISO_8859_1);
        Files.write(w.file, ansi);
        assertTrue(w.add(chest(OVER, 5, ME, null)));
        assertArrayEquals(ansi, Files.readAllBytes(w.file.resolveSibling(w.file.getFileName() + ".damaged-5")), "the letters are still in the copy");
    }

    @Test void aSlipInAProtectedBoxIsTold() throws IOException {
        WorldFile w = new WorldFile(dir, WORLD);
        Place box = Place.of(Place.PROTECTED, OVER, new Box(0, 60, 0, 9, 70, 9), Place.PLAYER, null, 1000);
        w.add(box);
        String t = Files.readString(w.file);
        for (String slip : List.of("0,60,0 9 70 9", "0 60 0 9 70")) {
            Files.writeString(w.file, t.replace("0 60 0 9 70 9", slip));
            assertEquals(1, w.read().unreadable().size(), slip);
        }
        Files.writeString(w.file, t.replace("\t1000\n", "\t1000\tbig\t\n"));
        assertEquals(List.of(), w.read().unreadable());
        assertTrue(w.read().closed(OVER, 0).getFirst().more().containsKey("big"), "a newer mod's word without a value");
        Place bigger = Place.of(Place.PROTECTED, OVER, new Box(0, 60, 0, 40, 70, 40), Place.PLAYER, null, 1000);
        assertTrue(w.add(bigger), "another box with the same corner");
        assertEquals(2, w.read().closed(OVER, 0).size());
    }

    @Test void aLineThatIsThereTwiceIsOnePlace() throws IOException {
        WorldFile w = new WorldFile(dir, WORLD);
        Place c = chest(OVER, 1, ME, "j1");
        w.add(c);
        String t = Files.readString(w.file), line = t.lines().filter(l -> l.startsWith("place")).findFirst().get() + "\n";
        Files.writeString(w.file, t.replace(line, line + line));
        assertEquals(List.of(c), w.read().places());
        assertTrue(w.remove(c));
        assertEquals(List.of(), w.read().places());
    }

    @Test void aNewerFileIsReadNotWritten() throws IOException {
        WorldFile w = new WorldFile(dir, WORLD);
        w.add(chest(OVER, 1, ME, "j1"));
        String t = Files.readString(w.file).replace("mcb-world\t1\n", "mcb-world\t2\n");
        Files.writeString(w.file, t);
        assertEquals(RecordStatus.NEWER, w.read().status());
        assertEquals(1, w.read().places().size());
        assertThrows(NewerVersionException.class, () -> w.add(chest(OVER, 2, ME, "j1")));
        assertThrows(NewerVersionException.class, () -> w.endJob("j1", 9000));
        assertEquals(t, Files.readString(w.file));
    }

    /** A half-written file: the whole lines count (a protected box must not be forgotten), and the file is kept beside the new one. */
    @Test void aDamagedFileIsSetAsideAndItsWholeLinesCount() throws IOException {
        WorldFile w = new WorldFile(dir, WORLD);
        Place box = Place.of(Place.PROTECTED, OVER, new Box(0, 60, 0, 9, 70, 9), Place.PLAYER, null, 1000);
        w.add(box);
        w.add(chest(OVER, 118, ME, "j1"));
        String cut = Files.readString(w.file).replace("\tj1\t1000\nend\n", "\tj1\t10");   // (still reads as a place, with a wrong time)
        Files.writeString(w.file, cut);
        assertEquals(RecordStatus.DAMAGED, w.read().status());
        assertEquals(List.of(box), w.read().places());
        assertTrue(w.add(chest(OVER, 7, ME, "j1")));
        assertEquals(List.of(box, chest(OVER, 7, ME, "j1")), w.read().places());
        assertTrue(Files.readString(w.file).contains(".damaged-1"), "the new file says so");
        assertEquals(cut, Files.readString(w.file.resolveSibling(w.file.getFileName() + ".damaged-1")));
        Files.write(w.file, new byte[300]);   // (zeros, as after a power cut)
        assertTrue(w.add(chest(OVER, 8, ME, "j1")));
        assertEquals(300, Files.size(w.file.resolveSibling(w.file.getFileName() + ".damaged-2")));
    }

    @Test void aDangerPlaceExpires() throws IOException {
        WorldFile w = new WorldFile(dir, WORLD);
        w.add(Place.of(Place.DANGER, OVER, Box.at(3, 11, 3), ME, null, 1000).with("until", "5000", 1000));
        w.add(chest(OVER, 1, ME, "j1"));
        w.add(chest(OVER, 2, ME, "j2"));
        assertEquals(1, w.read().places(Place.DANGER, OVER, 4999).size());
        assertEquals(0, w.read().places(Place.DANGER, OVER, 5000).size());
        w.endJob("j1", 4999);
        assertEquals(2, w.read().places().size(), "the other job's chest and the danger place");
        w.endJob("j1", 5000);
        assertEquals("j2", w.read().places().getFirst().job());
        assertEquals(1, w.read().places().size());
    }

    /** Another client: adds 40 chests as fast as it can. */
    public static final class Writer {
        public static void main(String[] a) throws Exception {
            for (int i = 0; i < 40; i++) for (int again = 0; ; again++) {
                try { if (!new WorldFile(Path.of(a[0]), WORLD).add(chest(OVER, Integer.parseInt(a[1]) + i, ME, null))) throw new AssertionError("refused"); break; }
                catch (IOException e) { if (again > 200) throw e; }
            }
        }
    }

    @Test void twoClientsAtOnceLoseNothing() throws Exception {
        List<String> cp = new ArrayList<>();
        for (Class<?> c : List.of(WorldFile.class, Writer.class, Test.class)) cp.add(Path.of(c.getProtectionDomain().getCodeSource().getLocation().toURI()).toString());
        List<Process> all = new ArrayList<>();
        for (int n = 0; n < 2; n++) all.add(new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-Xmx100m", "-cp", String.join(java.io.File.pathSeparator, cp),
            Writer.class.getName(), dir.toString(), "" + 100 * n).inheritIO().start());
        for (Process p : all) assertEquals(0, p.waitFor());
        assertEquals(80, new WorldFile(dir, WORLD).read().places().size());
    }

    @Test void aSlowWriteHoldsUpOnlyItsOwnFile() throws IOException {
        WorldFile a = new WorldFile(dir, WORLD), b = new WorldFile(dir, "singleplayer:other");
        boolean[] ok = new boolean[2];
        RecordFile.change(a.file, WorldFile.KIND, 1, 1000, t -> {
            Thread other = Thread.ofPlatform().start(() -> {
                try { ok[0] = b.add(chest(OVER, 1, ME, null)); a.add(chest(OVER, 1, ME, null)); } catch (IOException e) { ok[1] = true; }
            });
            try { other.join(); } catch (InterruptedException e) { throw new IOException(e); }
            return null;
        });
        assertTrue(ok[0]);
        assertTrue(ok[1], "the same file is busy");
    }

    @Test void aClientThatHangsWithTheLockDoesNotHangThisOne() throws Exception {
        WorldFile w = new WorldFile(dir, WORLD);
        Path java = Path.of(System.getProperty("java.home"), "bin", "java"), src = dir.resolve("Hold.java");
        Files.writeString(src, "import java.nio.channels.*; import java.nio.file.*; class Hold { public static void main(String[] a) throws Exception { try (var c = FileChannel.open(Path.of(a[0]), StandardOpenOption.CREATE, StandardOpenOption.WRITE); var l = c.lock()) { System.out.println(\"held\"); System.in.read(); } } }");
        Process p = new ProcessBuilder(java.toString(), "-Xmx200m", src.toString(), w.file + ".lock").redirectErrorStream(true).start();
        try {
            assertEquals("held", p.inputReader().readLine());
            long t = System.nanoTime();
            assertThrows(IOException.class, () -> w.add(chest(OVER, 1, ME, null)));
            assertTrue(System.nanoTime() - t < 5_000_000_000L, "250 ms, and time for a slow computer");
            t = System.nanoTime();
            assertTrue(new WorldFile(dir, "singleplayer:other").add(chest(OVER, 1, ME, null)), "another world's file is not locked");
        } finally { p.getOutputStream().close(); p.waitFor(); }
        assertTrue(w.add(chest(OVER, 1, ME, null)));
    }
}
