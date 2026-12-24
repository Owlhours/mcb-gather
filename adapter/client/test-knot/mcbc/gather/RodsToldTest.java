package mcbc.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import mcb.schem.Schem;
import mcbc.TestClient;
import mcbc.TestWorld;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** A build with copper bulbs says before the start how many blaze rods it lacks, and at peaceful that there are none to be had. */
class RodsToldTest {
    private static final BlockPos AT = new BlockPos(8, 80, 8);

    @AfterEach void end() { RunFixture.end(); }

    @Test void saidInThePlan() {
        for (Difficulty d : new Difficulty[] {Difficulty.PEACEFUL, Difficulty.NORMAL}) {
            Minecraft mc = TestWorld.fresh(AT);
            TestClient.set(mc.level, "worldBorder", new net.minecraft.world.level.border.WorldBorder());
            TestClient.set(mc.level, "clientLevelData", new net.minecraft.client.multiplayer.ClientLevel.ClientLevelData(d, false, false));
            RunFixture.glass();
            char[] ids = new char[9];
            java.util.Arrays.fill(ids, (char) Block.getId(net.minecraft.core.registries.BuiltInRegistries.BLOCK.getValue(net.minecraft.resources.Identifier.withDefaultNamespace("copper_bulb")).defaultBlockState()));
            GatherRun.Preview p = GatherRun.prepare(mc, "bulbs", new Schem(3, 1, 3, ids), AT.offset(6, 0, 6), null);
            // (nothing but bulbs: there is no run, and the reason names the rods)
            assertTrue(String.valueOf(p.error()).contains("nothing of it can be built: 9 Copper Bulb (needs 3 blaze rods, " + (d == Difficulty.PEACEFUL ? "which can't be had at peaceful)" : "and fighting blazes is not built yet)")), p.error());
        }
    }
}
