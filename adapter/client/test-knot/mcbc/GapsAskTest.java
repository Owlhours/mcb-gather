package mcbc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import mcb.schem.Schem;
import mcbc.gather.GatherRun;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** A block that can't be had: listed with its count and reason before the start, asked once, and the rest is built. */
class GapsAskTest {
    private static final BlockPos AT = new BlockPos(8, 80, 8), BOX = AT.offset(2, 0, 2);

    @AfterEach void end() {
        System.clearProperty("mcbc.gaps");
        Driver.supplies.clear();
        GatherRun.current = null;
    }

    /** 3 x 2 x 1, bottom up. */
    private static Schem box(Block... b) {
        mcb.mc.BlockFacts.install();
        mcb.build.StateInfo.init();
        char[] ids = new char[b.length];
        for (int i = 0; i < b.length; i++) ids[i] = (char) Block.getId(b[i].defaultBlockState());
        return new Schem(3, b.length / 3, 1, ids);
    }

    private static Schem withBeacons() {
        return box(Blocks.OAK_PLANKS, Blocks.OAK_PLANKS, Blocks.BEACON, Blocks.BEDROCK, Blocks.OAK_PLANKS, Blocks.BEACON);
    }

    private static List<String> told() { return TestWorld.player().told; }

    private static String line(String start) { return told().stream().filter(l -> l.contains(start)).findFirst().orElse(null); }

    @Test
    void theRestIsPlannedAndTheGapsAreNamed() {
        Minecraft mc = TestWorld.fresh(AT);
        GatherBridge.show(mc, "t", withBeacons(), BOX, "t 1 2 3", null);
        String out = line("Left out of the build");
        assertNotNull(out, told().toString());
        assertTrue(out.contains("2 Beacon (needs nether_star (needs mobs))"), out);
        assertTrue(out.contains("1 Bedrock (no player gets these in survival"), out);
        assertNull(line("Can't get this yet"), told().toString());
        assertTrue(line("within 60 s").contains("build the rest without what is left out"), line("within 60 s"));

        GatherRun.Preview p = GatherRun.prepare(mc, "t", withBeacons(), BOX, null);
        assertTrue(p.plan().cannot().isEmpty(), p.plan().cannot().toString());
        assertFalse(p.run().goal().containsKey("beacon"));
        assertEquals(3, p.run().goal().get("oak_planks"));
        assertEquals(Map.of(Items.BEACON, 2), p.run().gaps.items());
    }

    /** One beacon carried: one is built, the lower one. */
    @Test
    void whatIsThereIsUsed() {
        Minecraft mc = TestWorld.fresh(AT);
        mc.player.getInventory().setItem(0, new ItemStack(Items.BEACON));
        GatherRun.Preview p = GatherRun.prepare(mc, "t", withBeacons(), BOX, null);
        assertEquals(Map.of(Items.BEACON, 1), p.run().gaps.items());
        assertEquals(1, p.run().goal().get("beacon"));
        Job job = new Job(mc, "t", withBeacons(), BOX.getX(), BOX.getY(), BOX.getZ(), List.of());
        p.run().gaps.into(job);
        assertEquals(1, job.plan().need.get(mcb.mc.BlockFacts.itemId(Items.BEACON)));
    }

    /** What hangs on a gap is left out with it and not gathered. */
    @Test
    void whatHangsOnAGapIsNotGathered() {
        Minecraft mc = TestWorld.fresh(AT);
        GatherRun.Preview p = GatherRun.prepare(mc, "t", box(Blocks.OAK_PLANKS, Blocks.BEACON, Blocks.OAK_PLANKS, Blocks.AIR, Blocks.OAK_PRESSURE_PLATE, Blocks.AIR), BOX, null);
        assertNull(p.error());
        assertFalse(p.run().goal().containsKey("oak_pressure_plate"), p.run().goal().toString());
        assertTrue(p.run().leftOut.contains("can't stay without them: 1 "), p.run().leftOut);
    }

    @Test
    void nothingLeftToBuildDoesNotStart() {
        Minecraft mc = TestWorld.fresh(AT);
        GatherRun.Preview p = GatherRun.prepare(mc, "t", box(Blocks.BEACON, Blocks.BEACON, Blocks.BEACON), BOX, null);
        assertNotNull(p.error());
        assertTrue(p.error().contains("nothing of it can be built: 3 Beacon"), p.error());
    }

    /** The answer was for the list shown: a longer one is another question. */
    @Test
    void aYesIsForTheListShown() {
        GatherBridge.Gaps shown = new GatherBridge.Gaps(), now = new GatherBridge.Gaps();
        shown.items().put(Items.BEACON, 2);
        now.items().put(Items.BEACON, 1);
        assertTrue(now.within(shown));
        now.items().put(Items.BREWING_STAND, 1);
        assertFalse(now.within(shown));
        assertTrue(new GatherBridge.Gaps().within(shown));
    }

    /** -Dmcbc.gaps=no: as before, the build does not start while something is missing. */
    @Test
    void switchedOffItRefuses() {
        System.setProperty("mcbc.gaps", "no");
        Minecraft mc = TestWorld.fresh(AT);
        GatherRun.Preview p = GatherRun.prepare(mc, "t", withBeacons(), BOX, null);
        assertEquals(java.util.Set.of("beacon"), p.plan().cannot().keySet());
        assertTrue(p.run().gaps.items().isEmpty());
    }
}
