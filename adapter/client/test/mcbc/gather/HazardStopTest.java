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

/** Running from lava ends the step the way every other end does: keys let go, the open container closed. */
class HazardStopTest {
    @Test void theOpenContainerIsClosed() throws Exception {
        Client c = new Client();
        BlockPos at = new BlockPos(2, 64, 0);
        c.chest(at).setItem(0, new ItemStack(Items.DIAMOND, 3));
        Storage st = new Storage(new BlockPos(0, 64, 0), 32);
        Storage.Box b = new Storage.Box(at, null, "chest");
        b.read = true; b.items.put(Items.DIAMOND, 3);
        st.boxes.add(b);
        GatherRun r = c.run(new BlockPos(0, 64, 0), Map.of("diamond", 3), st, Client.facts());
        for (int i = 0; i < 100 && c.me.containerMenu == c.me.inventoryMenu; i++) GatherRun.tick(c.mc);
        assertNotSame(c.me.inventoryMenu, c.me.containerMenu);
        c.level.blocks.put(new BlockPos(-1, 64, 0), Blocks.FIRE.defaultBlockState());
        Client.set(GatherRun.class, "hazardN", r, 3);   // (it looks every 4th tick)
        GatherRun.tick(c.mc);
        assertEquals("walking away from lava", r.phase);
        assertSame(c.me.inventoryMenu, c.me.containerMenu);
    }

    /** Also while looking into the containers. */
    @Test void theSurveysOpenContainerIsClosed() {
        Client c = new Client();
        BlockPos at = new BlockPos(2, 64, 0);
        c.chest(at);
        GatherRunSurvey.with(c, new Storage.Box(at, null, "chest"));
        GatherRun r = GatherRun.current;
        for (int i = 0; i < 100 && c.me.containerMenu == c.me.inventoryMenu; i++) GatherRun.tick(c.mc);
        assertNotSame(c.me.inventoryMenu, c.me.containerMenu);
        c.level.blocks.put(new BlockPos(-1, 64, 0), Blocks.FIRE.defaultBlockState());
        Client.set(GatherRun.class, "hazardN", r, 3);
        GatherRun.tick(c.mc);
        assertEquals("walking away from lava", r.phase);
        assertSame(c.me.inventoryMenu, c.me.containerMenu);
    }
}
