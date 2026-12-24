package mcbc;

import static org.junit.jupiter.api.Assertions.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import mcb.build.StateInfo;
import mcb.schem.Schem;
import mcbc.gather.Client;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.Test;

/** (MCB_TOOLWORK, MCB_GRASSDIRT; on in gathered builds) A build with farmland, a dirt path and covered grass asks for dirt and tools. */
class ToolWorkGoalTest {
    static final BlockPos AT = new BlockPos(5, 64, 5);

    /** Farmland with wheat, a dirt path under air, grass under stone; grass under air (both grass cells are built with dirt: GrassSpread). */
    static Schem farm() {
        BlockState[] cells = {Blocks.FARMLAND.defaultBlockState(), Blocks.DIRT_PATH.defaultBlockState(), Blocks.GRASS_BLOCK.defaultBlockState(), Blocks.GRASS_BLOCK.defaultBlockState(),
            Blocks.WHEAT.defaultBlockState(), Blocks.AIR.defaultBlockState(), Blocks.STONE.defaultBlockState(), Blocks.AIR.defaultBlockState()};
        char[] ids = new char[8];
        for (int i = 0; i < 8; i++) ids[i] = (char) Block.getId(cells[i]);
        return new Schem(4, 2, 1, ids);
    }

    static Map<String, Integer> goal(Client c) {
        Map<String, Integer> out = new HashMap<>();
        for (Map.Entry<Item, Integer> e : GatherBridge.goal(c.mc(), farm(), AT, false, null, new GatherBridge.Gaps()).items().entrySet()) out.put(BuiltInRegistries.ITEM.getKey(e.getKey()).getPath(), e.getValue());
        return out;
    }

    @Test void dirtAndToolsAreAskedFor() {
        assertEquals(Map.of("dirt", 3, "grass_block", 1, "wheat_seeds", 1, "stone", 1, "stone_hoe", 2, "stone_shovel", 2, "cobblestone", 32), goal(new Client()));   // (no grass near: one real block to start from)
        assertEquals(List.of("cobblestone"), GatherBridge.tempKinds(farm(), false));   // (dirt is the build's)
    }

    /** Grass and dirt that stand in the box already: the covered grass stays, the soil only needs the tool. */
    @Test void whatIsThereIsUsed() {
        Client c = new Client();
        c.put(AT, Blocks.DIRT.defaultBlockState());
        c.put(AT.east(2), Blocks.GRASS_BLOCK.defaultBlockState());
        assertEquals(Map.of("dirt", 1, "grass_block", 1, "wheat_seeds", 1, "stone", 1, "stone_hoe", 2, "stone_shovel", 2, "cobblestone", 32), goal(c));
        Job job = new Job(c.mc(), "farm", farm(), AT.getX(), AT.getY(), AT.getZ(), List.of(), GatherBridge.setup(java.util.Set.of(), 0));
        assertEquals(List.of(), job.plan(i -> false).toBreak);
    }

    /** The grass block to start from can't be had: no cell is left out for it, dirt goes in and the text says where grass is wanted. */
    @Test void dirtWhereTheOneGrassBlockCannotBeHad() {
        GatherBridge.Gaps gaps = new GatherBridge.Gaps();
        gaps.items().put(Items.GRASS_BLOCK, 1);
        GatherBridge.Goal g = GatherBridge.goal(new Client().mc(), farm(), AT, false, null, gaps);
        assertEquals(4, g.items().get(Items.DIRT));
        assertFalse(g.items().containsKey(Items.GRASS_BLOCK));
        assertNull(g.leftOut());
        assertTrue(g.grass().contains("one grass block"), g.grass());
    }

    /** Only the hoe's work is left of the farm: that is something to build, whatever else can't be had. */
    @Test void soilToWorkIsSomethingToBuild() {
        Client c = new Client();
        Schem s = new Schem(1, 1, 1, new char[] {(char) Block.getId(Blocks.FARMLAND.defaultBlockState())});
        c.put(AT, Blocks.DIRT.defaultBlockState());
        GatherBridge.Goal g = GatherBridge.goal(c.mc(), s, AT, false, null, new GatherBridge.Gaps());
        assertTrue(g.build().isEmpty() && g.tools(), g.toString());
        c.put(AT, Blocks.FARMLAND.defaultBlockState());
        assertFalse(GatherBridge.goal(c.mc(), s, AT, false, null, new GatherBridge.Gaps()).tools());
    }

    @Test void aHoeCarriedIsUsed() {
        Client c = new Client();
        c.player().getInventory().setItem(3, new ItemStack(Items.IRON_HOE));
        Map<String, Integer> g = goal(c);
        assertEquals(1, g.get("iron_hoe"));
        assertFalse(g.containsKey("stone_hoe"), g.toString());
    }

    @Test void aBuildThatIsNotGatheredIsAsBefore() {
        Client c = new Client();
        goal(c);
        Job job = new Job(c.mc(), "farm", farm(), AT.getX(), AT.getY(), AT.getZ(), List.of());
        Map<String, Integer> need = new HashMap<>();
        job.plan(i -> false).need.forEach((i, n) -> need.put(BuiltInRegistries.ITEM.getKey(mcb.mc.BlockFacts.item(i)).getPath(), n));
        assertEquals(Map.of("farmland", 1, "dirt_path", 1, "grass_block", 2, "wheat_seeds", 1, "stone", 1), need);
        assertEquals(0, StateInfo.workTool[Block.getId(Blocks.DIRT_PATH.defaultBlockState())]);
    }
}
