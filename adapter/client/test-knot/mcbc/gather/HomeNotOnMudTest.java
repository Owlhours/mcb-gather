package mcbc.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;

import mcbc.TestWorld;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** The place to walk back to is never on mud (Baritone does not walk on it, see GatherBridge.R) while there is other ground. */
class HomeNotOnMudTest {
    private static final BlockPos AT = new BlockPos(8, 80, 8);

    @AfterEach void end() { RunFixture.end(); }

    @Test
    void theWayHomeEndsOnFirmGround() {
        Minecraft mc = TestWorld.fresh(AT);
        for (BlockPos q : BlockPos.betweenClosed(AT.offset(-4, -1, -4), AT.offset(4, -1, 4))) TestWorld.put(q, Blocks.MUD.defaultBlockState());
        TestWorld.put(AT.offset(-2, -1, -2), Blocks.GRASS_BLOCK.defaultBlockState());
        assertEquals(AT.offset(-2, 0, -2), GatherRun.standHome(mc.level, AT.offset(2, 0, 0), RunFixture.glass(), AT));
    }
}
