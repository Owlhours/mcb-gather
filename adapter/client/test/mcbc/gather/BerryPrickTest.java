package mcbc.gather;

import static org.junit.jupiter.api.Assertions.*;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** A sweet berry bush's 1-point prick does not pause a build; any other damage does. */
class BerryPrickTest {
    final Client c = new Client();
    final BlockPos at = new BlockPos(0, 64, 0);

    @AfterEach void end() { PausedBuild.clear(); }

    /** The builder's check on the tick the health went from 20 to {@code 20 - lost}. */
    private String check(float lost) { return check(lost, true); }

    private String check(float lost, boolean gathered) {
        Client.set(net.minecraft.world.entity.player.Player.class, "foodData", c.me, new net.minecraft.world.food.FoodData());
        PausedBuild job = new PausedBuild(c, "x");
        job.state("RUNNING");
        job.setup(0, gathered);
        job.set("lastHealth", 20f);
        c.me.lost = lost;
        return mcbc.Safety.check(c.mc, (mcbc.Job) job.job);
    }

    @Test void aPrickInTheBushGoesOn() {
        c.level.blocks.put(at, Blocks.SWEET_BERRY_BUSH.defaultBlockState());
        assertNull(check(1));
    }

    /** The player's own /mcbc build: any damage pauses it, as before. */
    @Test void aManualBuildPausesOnAPrickToo() {
        c.level.blocks.put(at, Blocks.SWEET_BERRY_BUSH.defaultBlockState());
        assertTrue(check(1, false).startsWith("took damage"));
    }

    @Test void moreThanAPrickPauses() {
        c.level.blocks.put(at, Blocks.SWEET_BERRY_BUSH.defaultBlockState());
        assertTrue(check(2).startsWith("took damage"));
    }

    @Test void aPointLostAnywhereElsePauses() {
        assertTrue(check(1).startsWith("took damage"));
    }
}
