package mcbc.gather;

import java.util.LinkedHashMap;
import java.util.Map;
import mcb.schem.Schem;
import mcbc.TestWorld;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

/** Gathering runs for the tests, made without /mcbc gather's walk through the plan. */
final class RunFixture {
    private RunFixture() { }

    /** A box of 2 x 2 x 2 glass. */
    static Schem glass() {
        char[] ids = new char[8];
        java.util.Arrays.fill(ids, (char) Block.getId(Blocks.GLASS.defaultBlockState()));
        mcb.mc.BlockFacts.install();
        mcb.build.StateInfo.init();
        return new Schem(2, 2, 2, ids);
    }

    /** A run, not started. */
    static GatherRun run(Minecraft mc, BlockPos origin, BlockPos home, Map<String, Integer> goal, Storage st) {
        String[] why = new String[1];
        GameFacts facts = GameFacts.read(mc, why);
        if (facts == null) throw new IllegalStateException(why[0]);
        return (GatherRun) TestWorld.make("mcbc.gather.GatherRun", "test", glass(), origin, home, new LinkedHashMap<>(goal), new LinkedHashMap<String, String>(), facts, st);
    }

    /** Leaves nothing behind for the next test. */
    static void end() {
        GatherRun.current = null;
        GatherRun.last = null;
        Storage.last = null;
        AimFree.digTarget = null;
        BaseGuard.clear();
        mcbc.Driver.supplies.clear();
        mcbc.Driver.job = null;
    }
}
