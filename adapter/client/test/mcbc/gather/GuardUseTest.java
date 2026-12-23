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

/** The guard lets a door or button be used with a block in hand (nothing is put down), and still refuses the block itself. */
class GuardUseTest {
    final Client c = new Client();

    boolean use(net.minecraft.world.level.block.state.BlockState s) {
        BlockPos p = new BlockPos(2, 64, 0);
        c.level.blocks.put(p, s);
        c.me.getInventory().setItem(0, new ItemStack(Items.DIRT, 5));
        return BaseGuard.allowsUse(c.me, InteractionHand.MAIN_HAND, new BlockHitResult(Vec3.atCenterOf(p), Direction.WEST, p, false));
    }

    @Test void whatOpensMayBeUsed() {
        BaseGuard.set(new BaseGuard(-10, -10, 10, 10, false, null, null));
        for (var b : List.of(Blocks.OAK_DOOR, Blocks.OAK_FENCE_GATE, Blocks.OAK_TRAPDOOR, Blocks.STONE_BUTTON, Blocks.LEVER)) assertTrue(use(b.defaultBlockState()), b.toString());
    }

    @Test void whatWouldPutABlockDownMayNot() {
        BaseGuard.set(new BaseGuard(-10, -10, 10, 10, false, null, null));
        for (var b : List.of(Blocks.STONE, Blocks.IRON_DOOR, Blocks.IRON_TRAPDOOR)) assertFalse(use(b.defaultBlockState()), b.toString());
    }
}
