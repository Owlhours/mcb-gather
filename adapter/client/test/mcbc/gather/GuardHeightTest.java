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

/** Every spot the run picks for a station in the base is one its own guard allows. */
class GuardHeightTest {
    @Test void theLowestSpotIsAllowed() {
        Client c = new Client();
        Storage st = new Storage(new BlockPos(0, 64, 0), 32);
        Storage.Box b = new Storage.Box(new BlockPos(2, 64, 0), null, "chest");
        b.read = true;
        st.boxes.add(b);
        GatherRun r = c.run(new BlockPos(0, 64, 0), Map.of("stone", 1), st, Client.facts());
        r.start(c.mc);
        // a pit beside the box (floor level 64), its bottom at 60, the player in it
        for (int x = -1; x <= 0; x++) for (int y = 60; y < 64; y++) c.level.blocks.put(new BlockPos(x, y, 0), Blocks.AIR.defaultBlockState());
        c.me.at(new BlockPos(0, 60, 0));
        BlockPos spot = r.placeSpot(c.mc, false);
        assertEquals(new BlockPos(-1, 60, 0), spot);
        assertTrue(BaseGuard.active().placeOk(spot));
    }

    /** While the walk back climbs, blocks may go down to 12 below the box floor and no deeper. */
    @Test void theClimbReachesTwelveBelowTheFloor() {
        Client c = new Client();
        Storage st = new Storage(new BlockPos(0, 64, 0), 32);
        Storage.Box b = new Storage.Box(new BlockPos(2, 64, 0), null, "chest");
        b.read = true;
        st.boxes.add(b);
        GatherRun r = c.run(new BlockPos(0, 64, 0), Map.of("stone", 1), st, Client.facts());
        r.start(c.mc);
        BaseGuard.active().climbDepth = (Integer) Client.get(GatherRun.class, "CLIMB_DEPTH", null);
        assertTrue(BaseGuard.active().placeOk(new BlockPos(0, 64 - 12, 0)));
        assertFalse(BaseGuard.active().placeOk(new BlockPos(0, 64 - 13, 0)));
    }
}
