package mcbc.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import mcb.gather.Recipe;
import mcb.gather.Step;
import mcbc.TestClient;
import mcbc.TestWorld;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** A pause in the middle of a dig ends the dig: after resuming, the attack is not held on the old block. */
class PauseLetsGoOfDigTest {
    private static final BlockPos AT = new BlockPos(8, 80, 8);

    @AfterEach void end() { RunFixture.end(); }

    /** A run that needs room for its crafting table and digs out the block beside it (a few ticks into it). */
    private static GatherRun digging(Minecraft mc) {
        TestWorld.put(AT.offset(1, 0, 0), Blocks.DIRT.defaultBlockState());
        GatherRun run = RunFixture.run(mc, AT.offset(30, 0, 0), AT, Map.of("glass", 8), null);
        Object craft = TestWorld.make("mcbc.gather.GatherRun$CraftAction", run,
            new Step.Craft(Recipe.craft("minecraft:chest", false, "chest", 1, List.of(List.of("oak_planks"))), 1));
        TestClient.set(craft, "sub", "dig");
        TestClient.set(craft, "digPos", AT.offset(1, 0, 0));
        TestClient.set(run, "action", craft);
        GatherRun.current = run;
        for (int i = 0; i < 3; i++) GatherRun.tick(mc);
        assertEquals(AT.offset(1, 0, 0), AimFree.digTarget);
        assertTrue(mc.options.keyAttack.isDown());
        return run;
    }

    @Test
    void theOldDigIsNotTakenUpAgainAfterAPause() {
        Minecraft mc = TestWorld.fresh(AT);
        GatherRun run = digging(mc);
        run.pause(mc, "test");
        run.resume(mc);
        AimFree.apply(mc);   // (Minecraft.handleKeybinds, before the run has planned anything new)
        assertFalse(AimFree.holding(), "the attack is held on " + AimFree.digTarget + ", the block of the dig before the pause");
    }
}
