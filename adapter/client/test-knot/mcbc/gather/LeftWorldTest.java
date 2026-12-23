package mcbc.gather;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import baritone.api.BaritoneAPI;
import java.util.List;
import java.util.Map;
import mcb.gather.Source;
import mcb.gather.Step;
import mcbc.TestClient;
import mcbc.TestWorld;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Leaving the world in the middle of a break by hand ends the run and gives Baritone its settings back. */
class LeftWorldTest {
    private static final BlockPos AT = new BlockPos(8, 80, 8);

    @AfterEach void end() { RunFixture.end(); }

    @Test
    void theRunEndsQuietlyWhenTheWorldIsGone() {
        Minecraft mc = TestWorld.fresh(AT);
        GatherRun run = RunFixture.run(mc, AT.offset(40, 0, 0), AT.offset(38, 0, 0), Map.of("oak_log", 8), null);
        BaritoneAPI.getSettings().allowInventory.value = false;   // (the user's own)
        TestClient.set(run, "saved", GatherBaritone.Saved.apply(List.of()));
        Object gather = TestWorld.make("mcbc.gather.GatherRun$GatherAction", run, new Step.Gather("oak_log", 8, new Source("oak_log", List.of("oak_log"), List.of(), 1)));
        TestClient.set(gather, "handPos", AT.offset(1, 0, 0));
        TestClient.set(run, "action", gather);
        GatherRun.current = run;
        // (Minecraft.disconnect)
        TestClient.set(mc, "gameMode", null);
        TestClient.set(mc, "level", null);
        TestClient.set(mc, "player", null);
        assertDoesNotThrow(() -> GatherRun.tick(mc));
        assertEquals(GatherRun.State.DONE, run.state());
        assertFalse(BaritoneAPI.getSettings().allowInventory.value);
    }
}
