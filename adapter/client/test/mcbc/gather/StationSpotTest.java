package mcbc.gather;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Map;
import mcb.gather.Recipe;
import mcb.gather.Step;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.inventory.AbstractFurnaceMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.Test;

/** A station is not put on a block whose screen the click opens: the furnace went for the top of the table beside it, the nearest spot of all. */
class StationSpotTest {
    final Client c = new Client();

    @Test void theFurnaceGoesDownBesideTheTable() {
        BlockPos table = new BlockPos(1, 64, 0);
        c.level.blocks.put(table, Blocks.CRAFTING_TABLE.defaultBlockState());
        GatherRun r = Smelts.run(c, 3);
        Object a = Smelts.action(r, 3);
        c.me.getInventory().setItem(2, new ItemStack(Items.FURNACE));
        for (int i = 0; i < 12; i++) c.play(a, 1);   // (the first spot: a refused one is given 20 ticks)
        assertInstanceOf(AbstractFurnaceMenu.class, c.me.containerMenu, r.log + " " + c.hands.used);
        assertFalse(c.hands.used.contains(table), "clicked the table");
        assertTrue(c.level.getBlockState(table.above()).isAir());
    }

    @Test void whatOpensIsNoGround() {
        BlockPos p = new BlockPos(3, 64, 0);
        for (var b : List.of(Blocks.CRAFTING_TABLE, Blocks.ENDER_CHEST, Blocks.ANVIL, Blocks.STONECUTTER)) {
            c.level.blocks.put(p, b.defaultBlockState());
            assertFalse(GatherRun.standOn(c.mc, p), b.toString());
        }
        for (var b : List.of(Blocks.STONE, Blocks.OAK_LEAVES, Blocks.OAK_LOG, Blocks.BEE_NEST, Blocks.SUSPICIOUS_SAND)) {
            c.level.blocks.put(p, b.defaultBlockState());
            assertTrue(GatherRun.standOn(c.mc, p), b.toString());
        }
    }
}
