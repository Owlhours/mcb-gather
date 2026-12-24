package mcbc.gather;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import mcbc.TestWorld;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** The base guard is there for the bot: while the run is paused the player breaks what they like in their own base. */
class GuardWhilePausedTest {
    private static final BlockPos AT = new BlockPos(8, 80, 8);

    @AfterEach void end() { RunFixture.end(); }

    @Test
    void aPauseGivesThePlayerTheirBaseBack() {
        Minecraft mc = TestWorld.fresh(AT);
        Storage st = new Storage(AT, 16);
        Storage.Box box = new Storage.Box(AT.offset(2, 0, 0), null, "chest");
        box.read = true;
        st.boxes.add(box);
        GatherRun run = RunFixture.run(mc, AT.offset(40, 0, 0), AT.offset(38, 0, 0), Map.of("glass", 8), st);
        GatherRun.current = run;
        TestWorld.call(run, "guardUp");
        BlockPos wall = AT.offset(1, 1, 0);
        assertFalse(BaseGuard.allowsBreak(wall));
        run.pause(mc, "you pressed forward");
        assertTrue(BaseGuard.allowsBreak(wall), "paused, and the player's own break in the base is refused");
        run.resume(mc);
        assertFalse(BaseGuard.allowsBreak(wall));
    }
}
