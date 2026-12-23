package mcbc.gather;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import mcb.gather.Recipe;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

/** Where the own walker runs to from lava: a cell to stand on some blocks away at the bot's own height, clear of lava, not the surface above. */
class FleeTest {
    final Client c = new Client();
    { OwnWalk.cancel(); reset(); }

    /** (no earlier flight; before the fix there is nothing to forget) */
    static void reset() { try { Client.set(OwnWalk.class, "fledAt", null, null); } catch (AssertionError e) { } }

    /** The cell the walk aims at. */
    BlockPos flee(BlockPos lava) throws Exception {
        org.junit.jupiter.api.Assumptions.assumeTrue(OwnWalk.ON, "the own walker is off in this run (tools/test-client.sh runs this class with it on)");
        try {
            GatherWalk.runAwayFrom(lava, 10);
            int x = (Integer) Client.get(OwnWalk.class, "gx", null), y = (Integer) Client.get(OwnWalk.class, "gy", null), z = (Integer) Client.get(OwnWalk.class, "gz", null);
            if ((Boolean) Client.get(OwnWalk.class, "xzOnly", null)) {
                var m = OwnWalk.class.getDeclaredMethod("columnY", net.minecraft.client.Minecraft.class, int.class, int.class, int.class);
                m.setAccessible(true);
                y = (Integer) m.invoke(null, c.mc, x, z, 64);
            }
            return new BlockPos(x, y, z);
        } finally { OwnWalk.cancel(); }
    }

    static double far(BlockPos p) { return Math.hypot(p.getX(), p.getZ()); }

    /** A cave 3 high under a roof 10 thick. */
    void cave() {
        for (int x = -24; x <= 24; x++) for (int z = -24; z <= 24; z++) for (int y = 67; y <= 76; y++) c.level.blocks.put(new BlockPos(x, y, z), Blocks.STONE.defaultBlockState());
    }

    @Test void inACaveItRunsAlongTheCave() throws Exception {
        cave();
        c.level.blocks.put(new BlockPos(1, 64, 0), Blocks.LAVA.defaultBlockState());
        BlockPos to = flee(new BlockPos(1, 64, 0));
        assertEquals(64, to.getY(), to.toShortString());
        assertTrue(to.getX() < 0 && far(to) >= 7, to.toShortString());
    }

    @Test void lavaInItsOwnColumnIsRunFromAsFar() throws Exception {
        c.level.blocks.put(new BlockPos(0, 66, 0), Blocks.LAVA.defaultBlockState());
        assertTrue(far(flee(new BlockPos(0, 66, 0))) >= 7);
    }

    @Test void moreLavaThatWayMeansAnotherWay() throws Exception {
        c.level.blocks.put(new BlockPos(1, 64, 0), Blocks.LAVA.defaultBlockState());
        for (int x = -14; x <= -6; x++) for (int z = -5; z <= 5; z++) c.level.blocks.put(new BlockPos(x, 63, z), Blocks.LAVA.defaultBlockState());
        BlockPos to = flee(new BlockPos(1, 64, 0));
        for (BlockPos q : BlockPos.betweenClosed(to.offset(-1, -1, -1), to.offset(1, 1, 1))) assertFalse(c.level.getBlockState(q).is(Blocks.LAVA), to.toShortString());
        assertTrue(far(to) >= 7, to.toShortString());
    }

    /** A tunnel along x with a pool in its floor to the east: rock straight away, so west along the tunnel and not along the pool. */
    @Test void notAlongThePool() throws Exception {
        for (int x = -24; x <= 24; x++) for (int z = -24; z <= 24; z++) for (int y = 64; y <= 72; y++)
            if (!((z == 0 || z == 1) && y <= 66)) c.level.blocks.put(new BlockPos(x, y, z), Blocks.STONE.defaultBlockState());
        for (int x = 0; x <= 4; x++) c.level.blocks.put(new BlockPos(x, 63, 1), Blocks.LAVA.defaultBlockState());
        BlockPos to = flee(new BlockPos(0, 63, 1));
        assertTrue(to.getX() <= -7, to.toShortString());
    }

    /** However often it flees from the same place, it does not run past the lava while another way is open. */
    @Test void neverTowardsItWhileThereIsAnotherWay() throws Exception {
        c.level.blocks.put(new BlockPos(1, 64, 0), Blocks.LAVA.defaultBlockState());
        for (int i = 0; i < 12; i++) { BlockPos to = flee(new BlockPos(1, 64, 0)); assertTrue(to.getX() <= 1, "flight " + (i + 1) + ": " + to.toShortString()); }
    }
}
