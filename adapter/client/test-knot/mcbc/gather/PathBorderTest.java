package mcbc.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import baritone.api.BaritoneAPI;
import baritone.api.Settings;
import baritone.api.event.events.PathEvent;
import java.util.List;
import mcbc.TestClient;
import mcbc.TestServer;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** {@code -Dmcbc.pathBorder}: Baritone's limit of steps into land that is not loaded, during a run and after it. */
class PathBorderTest {
    Settings.Setting<Integer> limit;
    GatherBaritone.Saved saved;

    @BeforeAll
    static void server() { TestServer.get(); }

    @BeforeEach
    void client() {
        TestClient.install(true);
        FakeBaritone.install();
        limit = BaritoneAPI.getSettings().pathingMaxChunkBorderFetch;
        limit.value = 70;   // (the player's own)
    }

    @AfterEach
    void down() {
        if (saved != null) saved.restore();
        System.clearProperty("mcbc.pathBorder");
        limit.value = limit.defaultValue;
    }

    void run(String property) {
        if (property != null) System.setProperty("mcbc.pathBorder", property);
        saved = GatherBaritone.Saved.apply(List.of(Blocks.CHEST));
    }

    void end() { saved.restore(); saved = null; }

    @Test
    void baritonesOwnValueIs50() { assertEquals(50, limit.defaultValue); }

    @Test
    void withoutThePropertyNothingChanges() {
        run(null);
        FakeBaritone.event(PathEvent.CALC_FAILED);
        assertEquals(70, limit.value);
        limit.value = 80;   // (the player sets it while the run is on)
        end();
        assertEquals(80, limit.value, "not ours: not touched at the end either");
    }

    @Test
    void aNumberHoldsForTheWholeRunAndThePlayersComesBack() {
        run("5000");
        assertEquals(5000, limit.value);
        FakeBaritone.event(PathEvent.CALC_FAILED);
        FakeBaritone.event(PathEvent.CALC_FINISHED_NOW_EXECUTING);
        assertEquals(5000, limit.value, "whatever the searches find");
        end();
        assertEquals(70, limit.value);
    }

    @Test
    void stuckLetsGoOnlyFromAFailedSearchToTheNextPath() {
        run("stuck:9000");
        assertEquals(70, limit.value, "a walk that goes well");
        FakeBaritone.event(PathEvent.NEXT_CALC_FAILED);
        assertEquals(70, limit.value, "the next piece, planned while it still walks: asked again at the end of this one");
        FakeBaritone.event(PathEvent.CALC_FAILED);
        assertEquals(9000, limit.value);
        FakeBaritone.event(PathEvent.CALC_STARTED);
        FakeBaritone.event(PathEvent.CALC_FAILED);
        assertEquals(9000, limit.value, "still none");
        FakeBaritone.event(PathEvent.CALC_FINISHED_NOW_EXECUTING);
        assertEquals(70, limit.value, "found");
        FakeBaritone.event(PathEvent.CALC_FAILED);
        end();
        assertEquals(70, limit.value, "ended while stuck");
        FakeBaritone.event(PathEvent.CALC_FAILED);
        assertEquals(70, limit.value, "the player's own walks after the run");
    }

    @Test
    void aPausedRunGivesItBackAndTakesItAgain() {
        run("stuck:9000");
        FakeBaritone.event(PathEvent.CALC_FAILED);
        end();
        run("stuck:9000");
        assertEquals(70, limit.value);
        FakeBaritone.event(PathEvent.CALC_FAILED);
        assertEquals(9000, limit.value, "listening once is enough");
        assertEquals(1, FakeBaritone.LISTENERS.size());
    }

    @Test
    void aValueNotUnderstoodStopsTheRunBeforeAnythingIsChanged() {
        Settings s = BaritoneAPI.getSettings();
        s.allowBreak.value = false;
        try {
            for (String bad : new String[] {"0", "-5", "many", "stuck", "stuck:", "stuck:x", "5000 "}) {
                System.setProperty("mcbc.pathBorder", bad);
                String m = assertThrows(IllegalArgumentException.class, () -> GatherBaritone.Saved.apply(List.of()), bad).getMessage();
                assertTrue(m.contains(bad), m);
                assertEquals(70, limit.value);
                assertEquals(false, s.allowBreak.value, "the player's settings as they were");
            }
        } finally { s.allowBreak.value = s.allowBreak.defaultValue; }
    }
}
