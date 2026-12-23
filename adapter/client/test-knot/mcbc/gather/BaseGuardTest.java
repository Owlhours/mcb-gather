package mcbc.gather;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import mcbc.TestClient;
import mcbc.TestLevel;
import mcbc.TestServer;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** What the base guard lets the client's right click do with a block in hand. */
class BaseGuardTest {
    Minecraft mc;
    TestLevel world;

    @BeforeAll
    static void server() { TestServer.get(); }

    @BeforeEach
    void client() {
        mc = TestClient.install(true);
        world = TestLevel.install(mc);
        TestLevel.carry(mc.player, Items.DIRT, 64);
        BaseGuard.set(new BaseGuard(0, 0, 20, 20, false, null, null));
    }

    @AfterEach
    void down() { BaseGuard.clear(); }

    boolean click(Block b) {
        world.put(b, 5, 64, 5);
        BlockPos p = new BlockPos(5, 64, 5);
        return BaseGuard.allowsUse(mc.player, InteractionHand.MAIN_HAND, new BlockHitResult(Vec3.atCenterOf(p), Direction.NORTH, p, false));
    }

    @Test
    void noBlockIsPutDownInTheBase() { assertFalse(click(Blocks.STONE)); }

    @Test
    void anIronDoorDoesNotOpenByHand() { assertFalse(click(Blocks.IRON_DOOR)); }

    /** Baritone right-clicks the doors and gates on its way open, whatever is in the hand. */
    @Test
    void aDoorOpensWithABlockInHand() {
        assertTrue(click(Blocks.OAK_DOOR), "oak door");
        assertTrue(click(Blocks.OAK_FENCE_GATE), "fence gate");
    }
}
