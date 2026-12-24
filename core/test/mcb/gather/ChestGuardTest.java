package mcb.gather;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Which unreached containers are guarded and where the zone ends. */
class ChestGuardTest {
    /** A world of natural ground with the given built cells. */
    private static ChestGuard.Around world(Set<List<Integer>> built) {
        return (x, y, z) -> built.contains(List.of(x, y, z));
    }

    private static boolean looks(ChestGuard.Around a) { return ChestGuard.looksBuilt(a, 0, 64, 0, 0, 64, 0); }

    private static ChestGuard zone(int x, int y, int z) { return new ChestGuard(new int[][] {{x, y, z}}, new int[][] {{x, y, z}}); }

    /** A chest in the middle of a sealed 11 x 11 room with a plank floor: the floor under it says it is built. */
    @Test void aSealedRoomIsBuiltAndGuardedWhole() {
        Set<List<Integer>> room = new HashSet<>();
        for (int x = -5; x <= 5; x++) for (int z = -5; z <= 5; z++) room.add(List.of(x, 63, z));
        assertTrue(looks(world(room)));
        ChestGuard g = zone(0, 64, 0);
        for (int x = -5; x <= 5; x++) for (int z = -5; z <= 5; z++) for (int y = 63; y <= 68; y++) assertTrue(g.covers(x, y, z), x + " " + y + " " + z);
    }

    @Test void oneBuiltBlockNearbyIsEnough() {
        assertTrue(looks(world(Set.of(List.of(5, 66, -5)))));
        assertFalse(looks(world(Set.of(List.of(6, 64, 0)))));
        assertFalse(looks(world(Set.of(List.of(0, 61, 0)))));
    }

    @Test void aChestInBareGroundIsNotGuarded() { assertFalse(looks(world(Set.of()))); }

    @Test void theOtherHalfOfADoubleChestIsNotABuiltBlock() {
        assertFalse(ChestGuard.looksBuilt(world(Set.of(List.of(1, 64, 0))), 0, 64, 0, 1, 64, 0));
    }

    /** Chests of three test worlds (sideways, below the start) leave the start and the surface alone, built or not. */
    @Test void buriedChestsOfTheThreeSeedsLeaveTheSurfaceAlone() {
        int[][] layouts = {{19, 12}, {32, 14}, {36, 14}, {42, 18}};
        for (int[] l : layouts) {
            ChestGuard g = zone(l[0], 64 - l[1], 0);
            assertFalse(g.meets(-48, 63, -48, 48, 90, 48), "nothing at the start's level or above");
        }
    }

    @Test void theZoneEndsBesideTheChestAndTheChestIsKept() {
        ChestGuard g = zone(100, 50, -20);
        assertTrue(g.covers(108, 50, -20));
        assertFalse(g.covers(109, 50, -20));
        assertFalse(g.covers(100, 50, -29));
        assertTrue(g.covers(100, 46, -20));
        assertFalse(g.covers(100, 45, -20));
        assertTrue(g.covers(100, 56, -20));
        assertFalse(g.covers(100, 57, -20));
        assertTrue(g.holds(100, 50, -20));
        assertFalse(g.holds(101, 50, -20));
        assertTrue(g.meets(108, 50, -20, 120, 52, -18));
        assertFalse(g.meets(109, 50, -20, 120, 52, -18));
        assertTrue(ChestGuard.NONE.isEmpty());
    }

    @org.junit.jupiter.api.Test void theNearestColumnClearOfTheZones() {
        ChestGuard two = new ChestGuard(new int[][] {{20, 64, 25}, {27, 64, 24}}, new int[][] {{20, 64, 25}, {27, 64, 24}});
        int[] c = two.clearColumn(13, 20, 2);   // (x 12..35 is guarded: 2 clear of it is 9)
        org.junit.jupiter.api.Assertions.assertArrayEquals(new int[] {9, 20}, c);
        org.junit.jupiter.api.Assertions.assertFalse(two.meets(c[0] - 2, 60, c[1] - 2, c[0] + 2, 70, c[1] + 2));
        org.junit.jupiter.api.Assertions.assertArrayEquals(new int[] {100, 100}, two.clearColumn(100, 100, 2));
    }
}
