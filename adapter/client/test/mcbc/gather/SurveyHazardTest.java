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

/** Lava beside the player during the survey: it walks away and goes on looking, instead of an internal error. */
class SurveyHazardTest {
    @Test void theSurveyGoesOnAfterFire() {
        Client c = new Client();
        var box = c.chest(new BlockPos(20, 64, 0));
        Storage st = GatherRunSurvey.with(c, new Storage.Box(new BlockPos(20, 64, 0), null, "chest"));
        GatherRun r = GatherRun.current;
        c.level.blocks.put(new BlockPos(1, 64, 0), Blocks.FIRE.defaultBlockState());
        c.ticks(r, 8);
        c.level.blocks.remove(new BlockPos(1, 64, 0));
        GatherBaritone.walk = p -> c.me.at(p.offset(-2, 0, 0));
        c.ticks(r, 1000);
        assertFalse(String.valueOf(r.endText).contains("internal error"), r.endText);
        assertTrue(st.boxes.get(0).read, String.valueOf(r.endText));
    }

    /** Fire beside the only way to a container: it is skipped after two tries, and the survey ends as a survey. */
    @Test void aContainerBehindFireIsSkipped() {
        Client c = new Client();
        c.chest(new BlockPos(20, 64, 0));
        Storage st = GatherRunSurvey.with(c, new Storage.Box(new BlockPos(20, 64, 0), null, "chest"));
        GatherRun r = GatherRun.current;
        c.level.blocks.put(new BlockPos(1, 64, 0), Blocks.FIRE.defaultBlockState());
        c.ticks(r, 3000);
        assertEquals("lava or fire on the way to it", st.boxes.get(0).skipped);
        assertTrue(r.endText.startsWith("surveyed"), r.endText);
    }
}
