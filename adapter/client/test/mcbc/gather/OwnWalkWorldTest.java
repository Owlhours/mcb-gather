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

/** The own walker's route search reads the world the player is in now, not the first one it walked in. */
class OwnWalkWorldTest {
    @Test void anotherWorldIsRead() throws Exception {
        Client a = new Client();
        var plan = OwnWalk.class.getDeclaredMethod("plan", net.minecraft.client.Minecraft.class);
        plan.setAccessible(true);
        var w = (mcb.bot.WalkPlan.World) Client.get(mcb.bot.WalkPlan.class, "w", plan.invoke(null, a.mc));
        BlockPos p = new BlockPos(3, 70, 3);
        a.level.blocks.put(p, Blocks.GLASS.defaultBlockState());
        assertEquals(net.minecraft.world.level.block.Block.getId(Blocks.GLASS.defaultBlockState()), w.get(3, 70, 3));
        Client b = new Client();
        b.level.blocks.put(p, Blocks.DIRT.defaultBlockState());
        w = (mcb.bot.WalkPlan.World) Client.get(mcb.bot.WalkPlan.class, "w", plan.invoke(null, b.mc));
        assertEquals(net.minecraft.world.level.block.Block.getId(Blocks.DIRT.defaultBlockState()), w.get(3, 70, 3));
    }
}
