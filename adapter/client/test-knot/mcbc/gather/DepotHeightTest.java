package mcbc.gather;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;
import java.util.Map;
import mcbc.TestWorld;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** The chest for the loads becomes a supply container of the build: it goes where the build takes one. */
class DepotHeightTest {
    private static final BlockPos AT = new BlockPos(8, 80, 8);

    @AfterEach void end() { RunFixture.end(); }

    @Test
    void theChestIsNotPutDownTooLowForTheBuild() {
        Minecraft mc = TestWorld.fresh(AT);
        // a slope: the box stands 2 up from where the bot, coming from below, is near enough to its spot beside the box
        for (BlockPos q : BlockPos.betweenClosed(AT.offset(2, 0, -8), AT.offset(8, 1, 8))) TestWorld.put(q, Blocks.STONE.defaultBlockState());
        BlockPos home = AT.offset(2, 2, 0), origin = AT.offset(4, 2, 0);
        GatherRun run = RunFixture.run(mc, origin, home, Map.of("glass", 8), new Storage(AT, 16));
        BlockPos spot = run.placeSpot(mc, true);
        assertNotNull(spot);
        TestWorld.put(spot, Blocks.CHEST.defaultBlockState());
        Object job = TestWorld.make("mcbc.Job", mc, "t", RunFixture.glass(), origin.getX(), origin.getY(), origin.getZ(), List.of(spot));
        assertNull(TestWorld.get(job, "layoutProblem"));
    }
}
