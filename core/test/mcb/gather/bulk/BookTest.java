package mcb.gather.bulk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class BookTest {
    @TempDir Path dir;

    private static Ledger.Cache row(int x, String owner, int n) {
        return new Ledger.Cache(Ledger.id("overworld", x, 64, 0), owner, "b", "cache", "overworld", x, 64, 0, Map.of("dirt", n), 1);
    }

    private static Map<Integer, String> rows(Ledger l) {
        return l.read().stream().collect(java.util.stream.Collectors.toMap(Ledger.Cache::x, c -> c.owner() + " " + c.total()));
    }

    @Test void onlyWhatThisRunChangedIsWrittenAndARowKeepsItsOwner() {
        Ledger l = new Ledger(dir.resolve("ledger.tsv"));
        l.put(row(1, "partner", 64), row(2, "partner", 64));
        Book book = new Book();
        l.read().forEach(book::loaded);
        l.put(row(1, "partner", 640));   // (the partner's newer row)
        book.write(l, List.of(row(1, "me", 64), row(2, "me", 64), row(3, "me", 5)), List.of());
        assertEquals(Map.of(1, "partner 640", 2, "partner 64", 3, "me 5"), rows(l));
        book.write(l, List.of(row(1, "me", 64), row(2, "me", 32)), List.of());
        assertEquals(Map.of(1, "partner 640", 2, "partner 32", 3, "me 5"), rows(l));
    }

    @Test void aGoneContainerIsTakenOffOnceAndOnlyIfTheRunHeldIt() {
        Ledger l = new Ledger(dir.resolve("ledger.tsv"));
        Book book = new Book();
        book.write(l, List.of(row(1, "me", 5)), List.of());
        l.put(row(2, "partner", 7));
        book.write(l, List.of(), List.of(row(1, "me", 5).id(), row(2, "me", 7).id()));
        assertEquals(Map.of(2, "partner 7"), rows(l));
        l.put(row(1, "partner", 9));   // (a new one put down there by the partner)
        book.write(l, List.of(), List.of(row(1, "me", 5).id()));
        assertEquals(Map.of(1, "partner 9", 2, "partner 7"), rows(l));
    }
}
