package mcbc.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import mcbc.TestServer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** What is in the hand when a block is dug: a tool only where it is quicker than the hand. */
class HeldToolTest {
    @BeforeAll
    static void server() { TestServer.get(); }

    private static GatherWorld holding(ItemStack... hotbar) {
        GatherWorld w = new GatherWorld(new BlockPos(0, 64, 0));
        for (int i = 0; i < hotbar.length; i++) w.player.getInventory().setItem(i, hotbar[i]);
        w.player.getInventory().setSelectedSlot(0);
        return w;
    }

    /** Own mining dug 614 of 1096 dirt and grass blocks with the pickaxe left in the hand from the stone before (Baritone 0 of 343): a use of it each. */
    @Test
    void aPickaxeIsPutAwayForDirt() {
        GatherWorld w = holding(new ItemStack(Items.WOODEN_PICKAXE), new ItemStack(Items.STONE_AXE), new ItemStack(Items.DIRT, 5));
        GatherRun.holdBestTool(w.mc, Blocks.DIRT.defaultBlockState());
        assertEquals(2, w.player.getInventory().getSelectedSlot(), "the dirt, not the axe either");
        GatherRun.holdBestTool(w.mc, Blocks.GRASS_BLOCK.defaultBlockState());
        assertEquals(2, w.player.getInventory().getSelectedSlot(), "nothing to change: the hand stays where it is");
    }

    @Test
    void theToolThatIsQuickerIsHeld() {
        GatherWorld w = holding(new ItemStack(Items.DIRT, 5), new ItemStack(Items.WOODEN_PICKAXE), new ItemStack(Items.WOODEN_SHOVEL));
        GatherRun.holdBestTool(w.mc, Blocks.STONE.defaultBlockState());
        assertTrue(w.player.getInventory().getSelectedItem().is(Items.WOODEN_PICKAXE));
        GatherRun.holdBestTool(w.mc, Blocks.DIRT.defaultBlockState());
        assertTrue(w.player.getInventory().getSelectedItem().is(Items.WOODEN_SHOVEL));
    }

    /** A silk touch pickaxe brought stone for the cobblestone wanted, with a plain one beside it : the plain one digs stone, the quick one the rest. */
    @Test
    void aSilkTouchPickaxeStaysInTheBagForStone() {
        ItemStack silk = new ItemStack(Items.DIAMOND_PICKAXE);
        silk.enchant(TestServer.get().registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT)
            .getOrThrow(net.minecraft.world.item.enchantment.Enchantments.SILK_TOUCH), 1);
        GatherWorld w = holding(silk, new ItemStack(Items.STONE_PICKAXE));
        GatherRun.holdBestTool(w.mc, Blocks.STONE.defaultBlockState());
        assertTrue(w.player.getInventory().getSelectedItem().is(Items.STONE_PICKAXE));
        GatherRun.holdBestTool(w.mc, Blocks.OBSIDIAN.defaultBlockState());
        assertTrue(w.player.getInventory().getSelectedItem().is(Items.DIAMOND_PICKAXE));
        GatherWorld only = holding(new ItemStack(Items.DIRT), silk);
        GatherRun.holdBestTool(only.mc, Blocks.STONE.defaultBlockState());
        assertTrue(only.player.getInventory().getSelectedItem().is(Items.DIAMOND_PICKAXE), "none other breaks it");
    }

    @Test
    void withToolsInEverySlotItDigsAllTheSame() {
        ItemStack[] all = new ItemStack[9];
        for (int i = 0; i < 9; i++) all[i] = new ItemStack(Items.WOODEN_PICKAXE);
        GatherWorld w = holding(all);
        GatherRun.holdBestTool(w.mc, Blocks.DIRT.defaultBlockState());
        assertEquals(0, w.player.getInventory().getSelectedSlot());
    }
}
