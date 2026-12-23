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

/** "Never uses a furnace of yours": one in the base, beside the build box, is used only if the run put it down. */
class OwnFurnaceTest {
    @Test void thePlayersFurnaceByTheBoxIsLeftAlone() {
        Client c = new Client();
        Storage st = new Storage(new BlockPos(0, 64, 0), 32);
        Storage.Box b = new Storage.Box(new BlockPos(2, 64, 0), null, "chest");
        b.read = true;
        st.boxes.add(b);
        GatherRun r = c.run(new BlockPos(0, 64, 0), Map.of("stone", 1), st, Client.facts());
        r.start(c.mc);
        c.level.blocks.put(new BlockPos(3, 64, 3), Blocks.FURNACE.defaultBlockState());   // (the box is at 1 64 1)
        assertNull(r.findStation(c.mc, Blocks.FURNACE, GatherRun.STATION_R));
    }

    /** The furnace an earlier run put there (stopped while smelting) is found again. */
    @Test void theRunsOwnFurnaceIsUsed() {
        Client c = new Client();
        GatherRun r = c.run(new BlockPos(0, 64, 0), Map.of("stone", 1), null, Client.facts());
        Storage st = new Storage(new BlockPos(0, 64, 0), 32);
        Storage.Box b = new Storage.Box(new BlockPos(2, 64, 0), null, "chest");
        b.read = true;
        st.boxes.add(b);
        r = c.run(new BlockPos(0, 64, 0), Map.of("stone", 1), st, Client.facts());
        r.start(c.mc);
        r.findStation(c.mc, Blocks.FURNACE, GatherRun.STATION_R);
        BlockPos at = new BlockPos(3, 64, 3);
        c.level.blocks.put(at, Blocks.FURNACE.defaultBlockState());
        @SuppressWarnings("unchecked") java.util.Set<BlockPos> placed = (java.util.Set<BlockPos>) Client.get(GatherRun.class, "placedStations", null);
        placed.add(at);
        GatherRun next = c.run(new BlockPos(0, 64, 0), Map.of("stone", 1), st, Client.facts());
        assertEquals(at, next.findStation(c.mc, Blocks.FURNACE, GatherRun.STATION_R));
        placed.clear();
    }
}
