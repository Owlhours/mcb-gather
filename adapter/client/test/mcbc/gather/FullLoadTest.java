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

/** A load that fills the whole inventory with blocks: the chest it is carried to can still be opened. */
class FullLoadTest extends Loads {
    /** 36 slots full of blocks leave no hand that can open the chest it is carried to. */
    @Test void aFullLoadCanBeLeftAtTheSite() {
        Storage st = storage(27);
        fill(20);   // 16 slots free, 27 stacks to fetch
        GatherRun r = c.run(home, Map.of("stone", 27 * 64), st);
        assertEquals("ok", c.play(Client.action(r, "HaulAction", Map.of(Items.STONE, 27 * 64), List.of(st.boxes.get(1))), 1000));
        assertTrue(dst.countItem(Items.STONE) > 0, "left at the site: " + dst.countItem(Items.STONE) + "; " + r.log);
    }

    /** One free slot and one stack to fetch: it is taken (and carried to the build), as with a hand free. */
    @Test void theOnlyFreeSlotIsUsed() {
        Storage st = storage(1);
        fill(35);
        GatherRun r = c.run(home, Map.of("stone", 64), st);
        assertEquals("ok", c.play(Client.action(r, "HaulAction", Map.of(Items.STONE, 64), List.of(st.boxes.get(1))), 1000), r.log.toString());
        assertEquals(64, GatherRun.count(c.me, Items.STONE));
        assertTrue(st.boxes.get(1).usable(), "nothing is wrong with the site's chest");
    }
}
