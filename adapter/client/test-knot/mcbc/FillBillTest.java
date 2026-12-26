package mcbc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import mcb.schem.Schem;
import mcbc.gather.GatherRun;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ComparatorBlock;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** (-Dmcbc.fill) What goes into the build's containers is on the bill, what can't be had is on the list and stops nothing. */
class FillBillTest {
    private static final BlockPos AT = new BlockPos(8, 80, 40), BOX = AT.offset(2, 0, 2);

    @AfterEach void end() {
        System.clearProperty("mcbc.fill");
        Driver.supplies.clear();
        Driver.last = null;
        GatherRun.current = null;
    }

    private static int id(Item i) { return mcb.mc.BlockFacts.itemId(i); }
    private static void carry(Minecraft mc, ItemStack... s) { for (int i = 0; i < s.length; i++) mc.player.getInventory().setItem(i, s[i]); }

    /** A dispenser, a dropper and an item filter ({@link #blocks} are carried: they need string and redstone), and coal in a furnace. */
    private static Schem machine() {
        return new Filled(5, 1, 1).put(0, 0, 0, Blocks.DISPENSER.defaultBlockState(), Filled.item(0, "arrow", 5), Filled.item(1, "water_bucket", 1), Filled.item(2, "oak_planks", 7))
            .put(1, 0, 0, Blocks.DROPPER.defaultBlockState(), Filled.item(0, "cobblestone", 1))
            .put(2, 0, 0, Blocks.HOPPER.defaultBlockState(), Filled.item(0, "torch", 41), Filled.named(Filled.item(1, "stick", 1)), Filled.named(Filled.item(2, "stick", 1)), Filled.named(Filled.item(3, "stick", 1)), Filled.named(Filled.item(4, "stick", 1)))
            .put(3, 0, 0, Blocks.COMPARATOR.defaultBlockState().setValue(ComparatorBlock.FACING, net.minecraft.core.Direction.WEST))
            .put(4, 0, 0, Blocks.FURNACE.defaultBlockState(), Filled.item(1, "coal", 3)).schem();
    }
    private static ItemStack[] blocks() { return new ItemStack[] {new ItemStack(Items.DISPENSER), new ItemStack(Items.DROPPER), new ItemStack(Items.HOPPER), new ItemStack(Items.COMPARATOR), new ItemStack(Items.FURNACE)}; }

    @Test void theGatherGoalHasTheContentsAndTheGapsAreNamed() {
        Minecraft mc = TestWorld.fresh(AT);
        carry(mc, blocks());
        GatherRun.Preview p = GatherRun.prepare(mc, "t", machine(), BOX, null);
        assertNull(p.error());
        assertEquals(Map.of(), p.plan().cannot());
        Map<String, Integer> goal = p.run().goal();
        assertEquals(7, goal.get("oak_planks"), goal.toString());
        assertEquals(1, goal.get("cobblestone"), goal.toString());
        assertEquals(41, goal.get("torch"), goal.toString());
        assertEquals(4, goal.get("oak_button"), "plain fillers for the renamed sticks: " + goal);
        assertFalse(goal.containsKey("arrow"), goal.toString());
        assertEquals(1, goal.get("water_bucket"), "the gatherer fills buckets now (FillAction): " + goal);
        String out = p.run().leftOut;
        assertTrue(out.contains("5 Arrow ("), out);
        assertTrue(out.contains("1 furnace's contents (ore, fuel"), out);
    }

    /** The same plan without the switch's contents: only the blocks, as before. */
    @Test void withoutContentsNothingChanges() {
        Minecraft mc = TestWorld.fresh(AT);
        carry(mc, blocks());
        Schem s = machine();
        s.filling = null;
        GatherRun.Preview p = GatherRun.prepare(mc, "t", s, BOX, null);
        assertEquals(java.util.Set.of("dispenser", "dropper", "hopper", "comparator", "furnace", "dirt"), p.run().goal().keySet());
        assertNull(p.run().leftOut);
    }

    @Test void theSwitchDecidesWhetherContentsAreReadAtAll() throws Exception {
        TestWorld.fresh(AT);
        mcb.mc.BlockFacts.install();
        Path f = Files.createTempFile("fill", ".nbt");
        net.minecraft.nbt.CompoundTag dropper = net.minecraft.nbt.TagParser.parseCompoundFully(
            "{size:[1,3,1],DataVersion:" + mcb.mc.GameStates.CURRENT + ",entities:[],palette:[{Name:\"minecraft:dropper\",Properties:{facing:\"up\",triggered:\"false\"}}],blocks:[{pos:[0,2,0],state:0,nbt:{id:\"minecraft:dropper\",Items:[{Slot:4b,id:\"minecraft:dirt\",count:3}]}}]}");
        net.minecraft.nbt.NbtIo.writeCompressed(dropper, f);
        assertNull(SchemFile.read(f).filling);
        System.setProperty("mcbc.fill", "on");
        Schem s = SchemFile.read(f).keepingHeight();
        assertEquals(1, s.filling.boxes.size());
        Job job = new Job(Minecraft.getInstance(), "t", s, BOX.getX(), BOX.getY(), BOX.getZ(), List.of());
        assertEquals(3, job.plan().need.get(id(Items.DIRT)));
        assertEquals(2, job.fill.boxes.get(0).y, "over the empty layers of the file");
    }

    /** An item that is short is taken off the contents before the blocks: here one of three cobblestone is the build's. */
    @Test void whatIsShortIsLeftOutOfTheContentsFirst() {
        Minecraft mc = TestWorld.fresh(AT);
        Schem s = new Filled(2, 1, 1).put(0, 0, 0, Blocks.COBBLESTONE.defaultBlockState()).put(1, 0, 0, Blocks.DROPPER.defaultBlockState(), Filled.item(0, "cobblestone", 2)).schem();
        Job job = new Job(mc, "t", s, BOX.getX(), BOX.getY(), BOX.getZ(), List.of());
        assertEquals(3, job.plan().need.get(id(Items.COBBLESTONE)));
        GatherBridge.Gaps g = new GatherBridge.Gaps();
        g.items().put(Items.COBBLESTONE, 2); g.why().put(Items.COBBLESTONE, "none here");
        g.into(job);
        Preview.Plan p = job.plan();
        assertEquals(1, p.need.get(id(Items.COBBLESTONE)));
        assertTrue(p.leftOut.contains("2 Cobblestone (none here)"), p.leftOut);
    }

    /** The dropper itself can't be had, so nothing is asked for its contents. */
    @Test void aContainerThatIsLeftOutGetsNothing() {
        Minecraft mc = TestWorld.fresh(AT);
        Job job = new Job(mc, "t", new Filled(2, 1, 1).put(0, 0, 0, Blocks.DISPENSER.defaultBlockState(), Filled.item(0, "arrow", 5)).put(1, 0, 0, Blocks.GLASS.defaultBlockState()).schem(), BOX.getX(), BOX.getY(), BOX.getZ(), List.of());
        job.gaps.put(id(Items.DISPENSER), 1);
        assertEquals(java.util.Set.of(id(Items.GLASS)), job.plan().need.keySet());
    }

    /** Items of old files get their names of today from the game's own fixers, and what those can't tell is named. */
    @Test void itemsOfOldFiles() {
        TestWorld.fresh(AT);
        var stack = Filled.tag("Slot", mcb.schem.Nbt.NumericTag.ofByte((byte) 0), "id", mcb.schem.Nbt.NumericTag.ofShort((short) 351), "Count", mcb.schem.Nbt.NumericTag.ofByte((byte) 9), "Damage", mcb.schem.Nbt.NumericTag.ofShort((short) 15));
        var game = new mcb.mc.GameItems();
        assertEquals("minecraft:bone_meal", game.today(stack, 99).id());
        assertEquals(9, game.today(stack, 99).count());
        assertEquals("minecraft:oak_boat", game.today(Filled.tag("id", "minecraft:boat", "Count", mcb.schem.Nbt.NumericTag.ofByte((byte) 1), "Damage", mcb.schem.Nbt.NumericTag.ofShort((short) 0)), 1343).id());
        assertNull(game.today(Filled.tag("id", "somemod:gear", "count", 1), 4000));
        assertFalse(game.today(Filled.tag("id", "minecraft:shears", "Count", mcb.schem.Nbt.NumericTag.ofByte((byte) 1), "tag", Filled.tag("Damage", 7)), 3465).special(), "worn is not special");
        assertTrue(game.today(Filled.tag("id", "minecraft:potion", "Count", mcb.schem.Nbt.NumericTag.ofByte((byte) 1), "tag", Filled.tag("Potion", "minecraft:water")), 3465).special());
        // (a number nobody has: the fixers give no item)
        var odd = Filled.tag("id", mcb.schem.Nbt.NumericTag.ofShort((short) 4095), "Count", mcb.schem.Nbt.NumericTag.ofByte((byte) 1), "Damage", mcb.schem.Nbt.NumericTag.ofShort((short) 0));
        assertNull(game.today(odd, 99));
    }
}
