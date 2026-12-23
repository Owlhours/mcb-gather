package mcbc.gather;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import mcbc.TestClient;
import mcbc.TestWorld;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Swimming up holds the jump key; a pause or a stop meanwhile lets go of it. */
class SurfacingKeysTest {
    private static final BlockPos AT = new BlockPos(8, 80, 8);

    @AfterEach void end() { RunFixture.end(); }

    private static GatherRun swimmingUp(Minecraft mc) {
        GatherRun run = RunFixture.run(mc, AT.offset(30, 0, 0), AT.offset(28, 0, 0), Map.of("glass", 8), null);
        TestClient.set(run, "action", TestWorld.make("mcbc.gather.GatherRun$WalkToSite", run));
        GatherRun.current = run;
        TestWorld.player().underWater = true;
        TestWorld.player().air = 100;
        for (int i = 0; i < 3; i++) GatherRun.tick(mc);
        assertTrue(mc.options.keyJump.isDown());
        return run;
    }

    @Test
    void aPauseLetsGoOfJump() {
        Minecraft mc = TestWorld.fresh(AT);
        swimmingUp(mc).pause(mc, "test");
        assertFalse(mc.options.keyJump.isDown(), "paused, and the jump key is still held down");
    }

    @Test
    void aStopLetsGoOfJump() {
        Minecraft mc = TestWorld.fresh(AT);
        swimmingUp(mc).stop(mc, "test");
        assertFalse(mc.options.keyJump.isDown(), "stopped, and the jump key is still held down");
    }
}
