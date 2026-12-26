package mcb.gather.bulk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LedgerTest {
    @TempDir Path dir;

    private Ledger fresh() { return new Ledger(dir.resolve("sub/ledger.tsv")); }

    private static Ledger.Cache cache(int x, String build, Map<String, Integer> items) {
        return new Ledger.Cache(Ledger.id("overworld", x, 64, -3), "Soak1", build, "cache", "overworld", x, 64, -3, items, 5);
    }

    @Test void cachesRoundTripWithOwnerAndAreReplacedById() {
        Ledger l = fresh();
        assertEquals(List.of(), l.read());
        l.put(cache(1, "b2-house", Map.of("cobblestone", 640, "oak_planks", 64)));
        Ledger.Cache c = new Ledger(l.file).read().get(0);
        assertEquals("Soak1", c.owner());
        assertEquals("overworld@1,64,-3", c.id());
        assertEquals(704, c.total());
        assertEquals(640, c.items().get("cobblestone"));
        l.put(cache(1, "b2-house", Map.of("cobblestone", 10)));
        assertEquals(1, l.read().size());
        assertEquals(10, l.read().get(0).total());
        l.remove(c.id());
        assertEquals(List.of(), l.read());
    }

    @Test void twoWritersOfOneFileKeepEachOthersCaches() {
        Ledger a = fresh(), b = fresh();
        a.put(cache(1, "a", Map.of("dirt", 1)));
        b.put(cache(2, "b", Map.of("dirt", 2)));
        a.put(cache(3, "a", Map.of("dirt", 3)), cache(4, "a", Map.of("dirt", 4)));
        assertEquals(4, b.read().size());
    }

    @Test void badHandEditedLinesAreSkipped() throws IOException {
        Ledger l = fresh();
        Files.createDirectories(l.file.getParent());
        Files.writeString(l.file, "# x\ncache\tid\to\tb\tcache\toverworld\t1 2\tdirt=3\t0\ncache\ti2\to\tb\tcache\toverworld\t1 2 3\tdirt=x\t0\n"
            + "junk\ncache\ti3\to\tb\tdepot\toverworld\t1 2 3\tdirt=3,glass=0\t7\n");
        assertEquals(List.of("i3"), l.read().stream().map(Ledger.Cache::id).toList());
        assertEquals(Map.of("dirt", 3), l.read().get(0).items());
    }

    @Test void linesItDoesNotUnderstandAreWrittenBackAsTheyWere() throws IOException {
        Ledger l = fresh();
        List<String> foreign = List.of("claim\ts0\tSoak2\t1700000000000", "cache\ti0\to\tb", "# my note",
            "cache\ti2\to\tb\tcache\toverworld\t1 2 3\tdirt=x\t0", "cache\ti3\to\tb\tcache\toverworld\t1 2 3\tdirt\t0",
            "cache\ti4\to\tb\tcache\toverworld\t1 2 3\tdirt=3\t0\ta-newer-column");
        Files.createDirectories(l.file.getParent());
        Files.writeString(l.file, String.join("\n", foreign) + "\n");
        assertEquals(List.of(), l.read());
        l.put(cache(1, "a", Map.of("dirt", 1)));
        l.put(cache(2, "a", Map.of("dirt", 2)));
        l.remove(Ledger.id("overworld", 1, 64, -3));
        List<String> now = Files.readAllLines(l.file);
        for (String line : foreign) assertEquals(1, now.stream().filter(line::equals).count(), line + " in " + now);
        assertEquals(1, now.stream().filter(s -> s.startsWith("# mcb gather ledger")).count(), "one header: " + now);
        assertEquals(1, l.read().size());
    }

    @Test void aTabInABuildNameDoesNotLoseTheLine() {
        Ledger l = fresh();
        l.put(cache(1, "my\tbuild\n2", Map.of("dirt", 1)));
        assertEquals("my build 2", l.read().get(0).build());
    }
}
