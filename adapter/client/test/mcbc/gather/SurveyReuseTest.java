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

/** A survey is used again only when it looked into (or gave up on) every container, and only in the world it was made in. */
class SurveyReuseTest {
    final Client c = new Client();
    final BlockPos here = new BlockPos(0, 64, 0);

    @Test void anInterruptedSurveyIsNotUsedAgain() {
        Storage st = new Storage(here, 32);
        Storage.Box seen = new Storage.Box(new BlockPos(2, 64, 0), null, "chest"), not = new Storage.Box(new BlockPos(9, 64, 0), null, "chest");
        seen.read = true;
        st.boxes.add(seen); st.boxes.add(not);
        Storage.last = st;   // (GatherRun.survey sets it before the first container is opened)
        assertNull(Storage.recent(here, 32));
        not.skipped = Storage.NO_WAY;
        assertSame(st, Storage.recent(here, 32));
    }
}
