package mcbc.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.Test;

/** What "near" means to the callers of walkNear. */
class OwnWalkNearTest {
    private static final net.minecraft.world.level.block.state.BlockState BED = Blocks.BEDROCK.defaultBlockState(), TABLE = Blocks.CRAFTING_TABLE.defaultBlockState();

    /** The station step's walk: a table 3 above the only floor. */
    @Test void aTableThreeUpIsStillWalkedTo() {
        WalkWorld w = new WalkWorld((x, y, z) -> y <= 0 ? BED : x == 12 && z == 0 && y <= 4 ? (y == 4 ? TABLE : BED) : WalkWorld.AIR, 0.5, 1, 0.5);
        BlockPos pos = new BlockPos(12, 4, 0);
        int t = 0;
        for (; t < 20 * 40 && !GatherRun.inReach(w.me, pos); t++) { if (t == 0 || !OwnWalk.walking()) OwnWalk.walkInReach(pos); w.tick(); }
        assertTrue(t < 20 * 40, "40 s later it stands at " + w.me.position() + ", eye to table " + w.me.getEyePosition().distanceTo(net.minecraft.world.phys.Vec3.atCenterOf(pos)));
    }

    /** From any place and any offset in the cell, near and far: the caller's own distance holds in the end. */
    @Test void theCallersTestHoldsFromAnywhere() {
        java.util.Random r = new java.util.Random(5);
        java.util.List<String> bad = new java.util.ArrayList<>();
        for (int k = 0; k < 240; k++) {
            int range = 1 + k % 3; double lim = range == 1 ? 2 : range + 1;
            double a = r.nextDouble() * 6.283, d = lim + 0.3 + r.nextDouble() * (k % 2 == 0 ? 2 : 15);
            double x = Math.cos(a) * d + 0.5, z = Math.sin(a) * d + 0.5;
            BlockPos home = new BlockPos(0, 1, 0);
            WalkWorld w = new WalkWorld(OwnWalkTest.flat(), x, 1, z);
            boolean ok = false;
            for (int t = 0; t < 300 && !ok; t++) {
                ok = Math.sqrt(w.me.blockPosition().distSqr(home)) <= lim;
                if (t == 0 || !OwnWalk.walking() && t % 40 == 0) OwnWalk.walkNear(home, range);
                w.tick();
            }
            if (!ok) bad.add("range " + range + " from " + x + "," + z + " -> " + w.me.position());
        }
        assertEquals(java.util.List.of(), bad);
    }
}
