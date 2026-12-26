package mcbc.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;

import mcbc.TestWorld;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Lava or fire next to the bot while it looks into the base's containers: it steps away and then goes on looking. */
class SurveyHazardTest {
    @AfterEach void end() { RunFixture.end(); }

    @Test
    void theSurveyGoesOnAfterAFireBesideTheBot() {
        BlockPos at = new BlockPos(8, 80, 8);
        Minecraft mc = TestWorld.fresh(at);
        TestWorld.put(at.offset(8, 0, 0), Blocks.CHEST.defaultBlockState());
        TestWorld.put(at.offset(1, 0, 0), Blocks.FIRE.defaultBlockState());   // (a fireplace the way to the chest passes)
        mcbc.Driver.supplies.add(at.offset(8, 0, 0));
        assertEquals(null, GatherRun.survey(mc, "t", RunFixture.glass(), at.offset(3, 0, 3), 16, st -> { }));
        GatherRun run = GatherRun.current;
        for (int i = 0; i < 8; i++) GatherRun.tick(mc);
        assertEquals("walking away from lava", run.phase);
        TestWorld.put(at.offset(1, 0, 0), Blocks.AIR.defaultBlockState());   // (it is away from the fire now)
        for (int i = 0; i < 250; i++) GatherRun.tick(mc);
        assertEquals(null, run.endText);
        assertEquals(GatherRun.State.SURVEY, run.state());
    }
}
