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

/** A container that opens after the run gave up on it is not taken for the next one. */
class LateMenuTest {
    @Test void theLateContentsAreNotTheNextContainers() { check(45); }

    @Test void norAfterAnyLag() { check(115); check(150); }

    void check(int lag) {
        Client c = new Client();
        BlockPos pa = new BlockPos(2, 64, 0), pb = new BlockPos(0, 64, 2);
        c.chest(pa).setItem(0, new ItemStack(Items.DIAMOND, 9));
        c.chest(pb).setItem(0, new ItemStack(Items.STONE, 9));
        c.hands.delay = lag;   // ticks until a menu opens: a server that lags for more than 1.5 s
        Storage st = GatherRunSurvey.with(c, new Storage.Box(pa, null, "chest"), new Storage.Box(pb, null, "chest"));
        GatherRun r = GatherRun.current;
        for (int i = 0; i < 1000 && GatherRun.current == r; i++) { c.hands.tick(c.me); GatherRun.tick(c.mc); }
        Storage.Box b = st.box(pb);
        assertEquals(0, b.count(Items.DIAMOND), "the first chest's contents noted for the second; " + r.log);
        assertTrue(!b.read || b.count(Items.STONE) == 9, r.log.toString());
    }
}
