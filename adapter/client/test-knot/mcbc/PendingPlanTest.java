package mcbc;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import mcb.schem.Schem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.Test;

/** The plan that a second /mcbc gather starts: only in the world it was made for (it names that world's chests and place). */
class PendingPlanTest {
    @Test
    void aPlanIsNotConfirmedInAnotherWorld() {
        BlockPos at = new BlockPos(8, 80, 8);
        Minecraft mc = TestWorld.fresh(at);
        char[] ids = new char[] {(char) Block.getId(Blocks.GLASS.defaultBlockState())};
        mcb.mc.BlockFacts.install();
        mcb.build.StateInfo.init();
        GatherBridge.show(mc, "t", new Schem(1, 1, 1, ids), at.offset(2, 0, 2), "t 1 2 3", null);
        assertTrue(GatherBridge.recentPlan(mc, "t"));
        assertTrue(GatherBridge.pending("t 1 2 3"));
        TestClient.set(mc, "level", TestClient.blank(ClientLevel.class));
        assertFalse(GatherBridge.recentPlan(mc, "t"));
        assertFalse(GatherBridge.pending("t 1 2 3"));
    }
}
