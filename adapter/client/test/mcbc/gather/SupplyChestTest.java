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

/** The chest for the build site has to be in the inventory: one lying in a supply container does not count as had. */
class SupplyChestTest {
    @Test void theChestIsTakenOutOfTheSupply() {
        Client c = new Client();
        BlockPos at = new BlockPos(2, 64, 0);
        c.chest(at).setItem(0, new ItemStack(Items.CHEST, 4));
        Storage st = new Storage(new BlockPos(0, 64, 0), 32);
        Storage.Box b = new Storage.Box(at, null, "chest");
        b.read = true; b.supply = true; b.items.put(Items.CHEST, 4);
        st.boxes.add(b);
        GatherRun r = c.run(new BlockPos(0, 64, 0), Map.of("stone", 5000), st, Client.facts());
        Client.set(GatherRun.class, "depotGoal", r, new java.util.LinkedHashMap<>(Map.of("chest", 2)));
        assertEquals(Map.of("chest", 2), r.plan(c.mc).take());
    }
}
