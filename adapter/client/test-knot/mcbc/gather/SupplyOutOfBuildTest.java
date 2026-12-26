package mcbc.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import mcbc.Driver;
import mcbc.TestWorld;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** A supply container the build at this site will refuse is said before anything is gathered, not after. */
class SupplyOutOfBuildTest {
    private static final BlockPos AT = new BlockPos(8, 80, 8);

    @AfterEach void end() { RunFixture.end(); }

    @Test
    void aSupplyChestTheBuildRefusesIsSaidAtOnce() {
        Minecraft mc = TestWorld.fresh(AT);
        BlockPos chest = AT.offset(-3, 7, 0);   // (upstairs: the box is 2 high)
        TestWorld.put(chest, Blocks.CHEST.defaultBlockState());
        Driver.supplies.add(chest);
        String build = mcbc.GatherBridge.layoutProblem(mc, "t", RunFixture.glass(), AT.offset(2, 0, 2), Driver.supplies);   // (what /mcbc build says)
        assertNotNull(build);
        assertTrue(build.contains("7 blocks higher"), build);
        // (with a survey it is a chest to carry from: GivenChestsTest; with the survey off nobody would fetch from it)
        GatherRun.Preview p = GatherRun.prepare(mc, "t", RunFixture.glass(), AT.offset(2, 0, 2), null);
        assertEquals(build, p.error());
    }

    /** One that is far away, in a chunk not loaded, says nothing yet: the plan is made. */
    @Test
    void aSupplyChestNotLoadedIsNotJudged() {
        Minecraft mc = TestWorld.fresh(AT);
        Driver.supplies.add(AT.offset(4000, 0, 0));
        GatherRun.Preview p = GatherRun.prepare(mc, "t", RunFixture.glass(), AT.offset(2, 0, 2), null);
        assertNull(p.error());
    }
}
