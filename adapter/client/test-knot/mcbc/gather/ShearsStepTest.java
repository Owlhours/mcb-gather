package mcbc.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;

import mcbc.TestClient;
import mcbc.TestServer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Where the shears are during a gather step: the miner picks its tool from the hotbar. */
class ShearsStepTest {
    static final BlockPos AT = new BlockPos(8, 64, 8);

    @BeforeAll
    static void server() { TestServer.get(); }

    @org.junit.jupiter.api.BeforeEach
    void on() { System.setProperty("mcbc.shears", "on"); }

    @AfterEach
    void end() { RunFixture.end(); System.clearProperty("mcbc.shears"); }

    /** A run doing the step, ticked once. */
    private static GatherRun ticked(GatherWorld w, String item, String block, String... tools) {
        TreeScan.enabled = false;
        GatherRun run = w.run(null, 0);
        GatherRun.GatherAction a = run.new GatherAction(GatherWorld.gather(item, 1, block, tools));
        GatherRun.current = run;
        TestClient.set(GatherRun.class, run, "action", a);
        a.tick(w.mc);
        TreeScan.enabled = true;
        return run;
    }

    /** The first hotbar slot with shears, or -1. */
    private static int onHotbar(GatherWorld w) {
        for (int i = 0; i < 9; i++) if (w.player.getInventory().getItem(i).is(Items.SHEARS)) return i;
        return -1;
    }

    @Test
    void forALeavesStepTheShearsAreOnTheHotbarButNotInItsLastSlot() {
        for (int from : new int[] {20, 8}) {
            GatherWorld w = new GatherWorld(AT);
            w.player.getInventory().setItem(from, new ItemStack(Items.SHEARS));
            ticked(w, "oak_leaves", "oak_leaves", "shears");
            int at = onHotbar(w);
            assertEquals(true, at >= 0 && at < 8, "shears from slot " + from + " are at " + at);
        }
    }

    /** A leaf in the canopy, two over the head: no path leads into it, it is sheared from below. */
    @Test
    void aLeafInReachIsShearedFromWhereTheBotStands() {
        GatherWorld w = new GatherWorld(AT);
        w.block(AT.below(), Blocks.STONE);
        w.block(AT.offset(1, 3, 0), Blocks.OAK_LEAVES);
        TestClient.set(Entity.class, w.player, "onGround", true);
        w.player.getInventory().setItem(3, new ItemStack(Items.SHEARS));
        GatherRun run = w.run(null, 0);
        GatherRun.GatherAction a = run.new GatherAction(GatherWorld.gather("oak_leaves", 1, "oak_leaves", "shears"));
        TreeScan.enabled = false;
        for (int i = 0; i < 12 && w.hands.breaking == null; i++) a.tick(w.mc);
        TreeScan.enabled = true;
        assertEquals(AT.offset(1, 3, 0), w.hands.breaking);
        assertEquals(Items.SHEARS, w.player.getMainHandItem().getItem());
    }

    @Test
    void theLeavesStandingInTheBuildBoxAreLeftThere() {
        GatherWorld w = new GatherWorld(AT);
        BlockPos box = AT.offset(2, 0, 0);   // (the run's box is 2 x 2 x 2)
        w.block(box, Blocks.OAK_LEAVES);
        w.player.getInventory().setItem(0, new ItemStack(Items.SHEARS));
        GatherRun run = w.run(null, 0);
        TestClient.set(GatherRun.class, run, "schem", RunFixture.glass());
        TestClient.set(GatherRun.class, run, "origin", box);
        GatherRun.GatherAction a = run.new GatherAction(GatherWorld.gather("oak_leaves", 1, "oak_leaves", "shears"));
        TreeScan.enabled = false;
        a.tick(w.mc);
        TreeScan.enabled = true;
        // (the own miner keeps its own set of what to leave alone; Baritone has a blacklist)
        java.util.Collection<?> left = OwnMine.FLAG ? (java.util.Collection<?>) GatherWorld.get(OwnMine.class, null, "never") : GatherWorld.leftOut();
        org.junit.jupiter.api.Assertions.assertTrue(left.contains(box), "the box's leaves are not left alone: " + left);
    }

    @Test
    void forASaplingStepTheShearsAreOffTheHotbarAndNotPickedForTheLeaves() {
        GatherWorld w = new GatherWorld(AT);
        w.player.getInventory().setItem(0, new ItemStack(Items.SHEARS));
        w.player.getInventory().setSelectedSlot(0);
        ticked(w, "oak_sapling", "oak_leaves");
        assertEquals(-1, onHotbar(w), "shears still on the hotbar: a sheared leaf drops no sapling");
        GatherRun.holdBestTool(w.mc, Blocks.OAK_LEAVES.defaultBlockState());
        assertEquals(-1, onHotbar(w), "shears picked as the best tool");
    }
}
