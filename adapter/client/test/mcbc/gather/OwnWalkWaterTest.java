package mcbc.gather;

import static org.junit.jupiter.api.Assertions.assertTrue;

import mcb.bot.WalkGate;
import mcb.bot.WalkPlan;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Through water one deep the bot walks with jump held and floats: a cell it cuts the corner at counts as passed there as on dry ground (seen: 97 stalls of
 * 3 s in 25 minutes, beside the cell it had just gone by).
 */
class OwnWalkWaterTest {
    @AfterEach void clear() { GatherRun.current = null; OwnWalk.cancel(); }

    private static int next(boolean floats) {
        Client c = new Client();
        if (mcb.build.StateInfo.N == 0) mcb.build.StateInfo.init();
        for (int x = -4; x <= 30; x++) for (int z = -4; z <= 30; z++) c.level.blocks.put(new BlockPos(x, 64, z), Blocks.WATER.defaultBlockState());
        OwnWalk.getTo(new BlockPos(20, 64, 20));
        // the staircase the 4-way search draws, all walk steps
        int n = 9;
        WalkPlan.Leg l = new WalkPlan.Leg();
        l.length = n; l.xyz = new int[3 * n]; l.move = new byte[n];
        for (int k = 0; k < n; k++) { l.xyz[3 * k] = (k + 1) / 2; l.xyz[3 * k + 1] = 64; l.xyz[3 * k + 2] = k / 2; }
        Client.set(OwnWalk.class, "leg", null, l); Client.set(OwnWalk.class, "idx", null, 1);
        Client.set(OwnWalk.class, "gate", null, new WalkGate());
        // on the straight line across it, 0.7 from the middle of cell 1
        c.me.at(new BlockPos(1, 64, 1));
        Client.set(net.minecraft.world.entity.Entity.class, "position", c.me, new Vec3(1.05, 64.1, 1.05));
        c.me.wet = c.me.air = floats;
        OwnWalk.tick(c.mc);
        return (Integer) Client.get(OwnWalk.class, "idx", null);
    }

    @Test void aCornerCutOnTheGroundIsPassed() { assertTrue(next(false) > 1); }

    @Test void aCornerCutAfloatIsPassed() { assertTrue(next(true) > 1); }
}
