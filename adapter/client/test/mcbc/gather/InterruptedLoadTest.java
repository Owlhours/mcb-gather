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

/** A load the player (or lava) interrupted is still taken to the chest at the build site afterwards. */
class InterruptedLoadTest extends Loads {
    @Test void aLoadInterruptedOnTheWayIsLeftThereAfterwards() {
        Storage st = storage(27);
        fill(20);
        c.me.getInventory().setItem(0, new ItemStack(Items.IRON_PICKAXE));   // (a hand that can open)
        GatherRun r = c.run(home, Map.of("stone", 27 * 64), st);
        Map<net.minecraft.world.item.Item, Integer> all = Map.of(Items.STONE, 27 * 64);
        Object first = Client.action(r, "HaulAction", all, List.of(st.boxes.get(1)));
        for (int i = 0; i < 200 && GatherRun.count(c.me, Items.STONE) == 0; i++) c.play(first, 1);
        int load = GatherRun.count(c.me, Items.STONE);
        assertTrue(load > 0);
        // paused here: the action is dropped; resumed: a new one for what is still in the base's chest
        String end = c.play(Client.action(r, "HaulAction", Map.of(Items.STONE, src.countItem(Items.STONE)), List.of(st.boxes.get(1))), 1000);
        assertEquals("ok", end, r.log.toString());
        assertTrue(dst.countItem(Items.STONE) >= load, r.log.toString());
    }
}
