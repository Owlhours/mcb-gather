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

/** Mining after the walk to a seed map place leaves the base's blocks and the own walker's pillars alone, as mining before it does. */
class SeedMineTest {
    @Test void theBasesBlocksStayOffTheList() throws Exception {
        Client c = new Client();
        BlockPos wall = new BlockPos(4, 64, 0);
        c.level.blocks.put(wall, Blocks.OAK_LOG.defaultBlockState());
        Storage st = new Storage(new BlockPos(0, 64, 0), 32);
        Storage.Box b = new Storage.Box(new BlockPos(2, 64, 0), null, "chest");
        b.read = true;
        st.boxes.add(b);
        st.setBase(8);
        GatherRun r = c.run(new BlockPos(0, 64, 0), Map.of("oak_log", 4), st, Client.facts());
        Object a = Client.action(r, "GatherAction", new mcb.gather.Step.Gather("oak_log", 4, new mcb.gather.Source("oak_log", List.of("oak_log"), List.of(), 1), List.of("oak_log")));
        var end = a.getClass().getDeclaredMethod("endSeeding", net.minecraft.client.Minecraft.class);
        end.setAccessible(true);
        end.invoke(a, c.mc);
        assertEquals(java.util.Set.of(wall), GatherBaritone.never);
    }
}
