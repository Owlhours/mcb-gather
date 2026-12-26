package mcb.gather;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Set;
import org.junit.jupiter.api.Test;

class LavaSealTest {
    private static int[] next(Set<String> lava, Set<String> not) {
        return LavaSeal.next(new LavaSeal.World() {
            @Override public boolean lava(int x, int y, int z) { return lava.contains(x + " " + y + " " + z); }
            @Override public boolean placeable(int x, int y, int z) { return !not.contains(x + " " + y + " " + z); }
        }, 5, 60, 5);
    }

    @Test void noLava() { assertNull(next(Set.of(), Set.of())); }

    @Test void lavaThatDoesNotTouchTheBody() { assertNull(next(Set.of("6 60 6", "5 63 5", "5 59 5", "7 60 5"), Set.of())); }

    @Test void theUpperOneFirst() { assertArrayEquals(new int[] {5, 61, 6}, next(Set.of("6 60 5", "5 61 6"), Set.of())); }

    @Test void theNextWhenThatCannotBeShut() { assertArrayEquals(new int[] {6, 60, 5}, next(Set.of("6 60 5", "5 61 6"), Set.of("5 61 6"))); }

    @Test void itsOwnCellsAreNotFilled() { assertNull(next(Set.of("5 60 5", "5 61 5"), Set.of())); }
}
