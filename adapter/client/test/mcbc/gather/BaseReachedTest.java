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

/** A container the bot stood at but could not open is still part of the base (one it could not get to is not). */
class BaseReachedTest {
    final Client c = new Client();

    Storage survey(boolean reach) {
        BlockPos at = new BlockPos(20, 64, 0);
        c.level.blocks.put(at, Blocks.CHEST.defaultBlockState());   // (no menu: a block on top of it)
        Storage st = GatherRunSurvey.with(c, new Storage.Box(at, null, "chest"));
        GatherRun r = GatherRun.current;
        if (reach) GatherBaritone.walk = p -> c.me.at(p.offset(-2, 0, 0));
        c.ticks(r, 3000);
        assertNull(GatherRun.current);
        assertFalse(st.boxes.get(0).read);
        st.setBase(24);
        return st;
    }

    @Test void aChestThatDoesNotOpenIsStillTheBase() {
        Storage st = survey(true);
        assertTrue(st.boxes.get(0).skipped.startsWith("it does not open"), st.boxes.get(0).skipped);
        assertTrue(st.hasBase);
        assertTrue(st.inBase(20, 64, 0, 0));
    }

    @Test void aChestItCannotGetToIsNot() {
        assertFalse(survey(false).hasBase);
    }
}
