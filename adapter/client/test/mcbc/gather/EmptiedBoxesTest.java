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

/** Containers emptied since the survey: each is tried once, and the run goes on as long as another one has the item. */
class EmptiedBoxesTest {
    @Test void theFourthChestStillCounts() {
        Client c = new Client();
        Storage st = new Storage(new BlockPos(0, 64, 0), 32);
        for (int i = 0; i < 4; i++) {
            BlockPos at = new BlockPos(5 + 5 * i, 64, 0);
            var box = c.chest(at);
            if (i == 3) box.setItem(0, new ItemStack(Items.DIAMOND, 3));
            Storage.Box b = new Storage.Box(at, null, "chest");
            b.read = true; b.items.put(Items.DIAMOND, 3);
            st.boxes.add(b);
        }
        GatherBaritone.walk = p -> c.me.at(p.offset(-2, 0, 0));
        GatherRun r = c.run(new BlockPos(0, 64, 0), Map.of("diamond", 3), st, Client.facts());
        for (int i = 0; i < 1000 && GatherRun.current == r && GatherRun.count(c.me, Items.DIAMOND) == 0; i++) GatherRun.tick(c.mc);
        assertEquals(3, GatherRun.count(c.me, Items.DIAMOND), r.endText + " " + r.log);
    }
}
