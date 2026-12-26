package mcbc.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import mcbc.TestServer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** One gather step ({@link GatherRun.GatherAction}), ticked in a world the test makes, with Baritone taking its orders. */
class GatherActionTest {
    static final BlockPos AT = new BlockPos(8, 64, 8);

    @BeforeAll
    static void server() { TestServer.get(); }

    /** The seed map's worker waits while a test runs: what the lookups answer is up to the test. */
    private final CountDownLatch over = new CountDownLatch(1);

    @BeforeEach
    void hold() { SeedMap.POOL.execute(() -> { try { over.await(); } catch (InterruptedException e) { /* on */ } }); }

    @AfterEach
    void on() { over.countDown(); TreeScan.enabled = true; }

    /** Ticks until the condition holds; how many ticks that took. */
    private static int until(GatherWorld w, GatherRun.GatherAction a, int most, java.util.function.BooleanSupplier c) {
        for (int i = 1; i <= most; i++) {
            assertNull(a.tick(w.mc), "the step ended");
            if (c.getAsBoolean()) return i;
        }
        throw new AssertionError("not within " + most + " ticks");
    }

    // ---- by hand in water

    private static GatherRun.GatherAction breakingByHand(GatherWorld w) {
        w.block(AT.offset(6, 0, 0), Blocks.OAK_LOG);   // (out of reach: it swims there)
        w.inWater(true);
        GatherRun.GatherAction a = w.run(null, 0).new GatherAction(GatherWorld.gather("oak_log", 1, "oak_log"));
        until(w, a, 20 * 35, () -> a.handPos != null);
        assertNull(a.tick(w.mc));
        assertTrue(w.mc.options.keyUp.isDown() && w.mc.options.keyJump.isDown(), "swimming to the log");
        return a;
    }

    @Test
    void theKeysAreLetGoWhenTheLastItemComesInWhileBreakingByHand() {
        TreeScan.enabled = false;
        GatherWorld w = new GatherWorld(AT);
        GatherRun.GatherAction a = breakingByHand(w);
        w.player.getInventory().setItem(0, new ItemStack(Items.OAK_LOG));
        assertEquals("ok", a.tick(w.mc));
        assertFalse(w.mc.options.keyUp.isDown(), "forward key still held after the step");
        assertFalse(w.mc.options.keyJump.isDown(), "jump key still held after the step");
    }

    @Test
    void theKeysAreLetGoWhenTheTreeScanTakesOver() {
        GatherWorld w = new GatherWorld(AT);
        GatherRun.GatherAction a = breakingByHand(w);
        until(w, a, 20 * 30, () -> a.locating);
        assertFalse(w.mc.options.keyUp.isDown(), "forward key still held while the scan runs");
        assertFalse(w.mc.options.keyJump.isDown(), "jump key still held while the scan runs");
        assertNull(a.handPos, "still set to break the old log after the walk to another tree");
    }

    @Test
    void stoneIsBrokenByHandWithThePickaxe() {
        GatherWorld w = new GatherWorld(AT);
        w.block(AT.offset(2, 1, 0), Blocks.STONE);
        w.inWater(true);
        w.player.getInventory().setItem(0, new ItemStack(Items.DIRT, 5));
        w.player.getInventory().setItem(3, new ItemStack(Items.WOODEN_PICKAXE));
        w.player.getInventory().setSelectedSlot(0);
        GatherRun.GatherAction a = w.run(null, 0).new GatherAction(GatherWorld.gather("cobblestone", 1, "stone", "wooden_pickaxe"));
        until(w, a, 20 * 35, () -> w.hands.breaking != null);
        assertEquals(Items.WOODEN_PICKAXE, w.player.getMainHandItem().getItem(), "what the stone is broken with");
    }

    // ---- what is in sight

    private static final BlockPos CHEST = AT.offset(-30, 0, 0);

    @Test
    void theBasesOwnLogsAreNoTreeInSight() {
        GatherWorld w = new GatherWorld(AT);
        w.block(CHEST.offset(2, 0, 0), Blocks.OAK_LOG);   // (a post of the house)
        GatherRun.GatherAction a = w.run(CHEST, 8).new GatherAction(GatherWorld.gather("oak_log", 4, "oak_log"));
        a.tick(w.mc);
        a.tick(w.mc);
        a.tick(w.mc);
        assertTrue(a.locating, "no log it may take is in sight, and no tree is looked for");
    }

    @Test
    void theBasesOwnSandDoesNotKeepTheSeedMapFromBeingAsked() {
        GatherWorld w = new GatherWorld(AT);
        w.block(CHEST.offset(2, 0, 0), Blocks.SAND);
        GatherRun.GatherAction a = w.run(CHEST, 8).new GatherAction(GatherWorld.gather("sand", 4, "sand"));
        until(w, a, 20 * 60, () -> a.seeding);
    }

    @Test
    void sandUnderWaterDoesNotKeepTheSeedMapFromBeingAsked() {
        GatherWorld w = new GatherWorld(AT);
        w.block(AT.offset(20, -3, 0), Blocks.SAND);
        w.block(AT.offset(20, -2, 0), Blocks.WATER);
        GatherRun.GatherAction a = w.run(null, 0).new GatherAction(GatherWorld.gather("sand", 4, "sand"));
        until(w, a, 20 * 60, () -> a.seeding);
    }

    // ---- the seed map's places

    /** The step at the moment it asks the seed map, which answers with these places. */
    private static GatherRun.GatherAction seeding(GatherWorld w, GatherRun run, SeedMap.Spot... places) {
        GatherRun.GatherAction a = run.new GatherAction(GatherWorld.gather("sand", 4, "sand"));
        until(w, a, 20 * 60, () -> a.seeding);
        a.seedQ = CompletableFuture.completedFuture(List.of(places));
        a.spots = null;
        return a;
    }

    @Test
    void aWalkToAPlaceThatWasCancelledIsOrderedAgain() {
        GatherWorld w = new GatherWorld(AT);
        SeedMap.Spot far = new SeedMap.Spot(AT.getX() + 500, AT.getZ(), "desert", 500);
        GatherRun.GatherAction a = seeding(w, w.run(null, 0), far);
        until(w, a, 20, GatherBaritone::walking);
        for (int i = 0; i < 20 * 5; i++) assertNull(a.tick(w.mc));
        GatherBaritone.cancel();   // (as GatherRun.surface does when the air runs out while it swims there)
        for (int i = 0; i < 20 * 10; i++) assertNull(a.tick(w.mc));
        assertTrue(a.seeding, "gave the place up 500 blocks away from it");
        assertTrue(GatherBaritone.walking(), "not walking to the place any more");
    }

    @Test
    void afterTheSeedMapBaritoneStillLeavesTheBaseAlone() {
        GatherWorld w = new GatherWorld(AT);
        BlockPos chest = AT.offset(-90, 0, 0), own = chest.offset(2, 0, 0);
        w.block(own, Blocks.SAND);
        GatherRun run = w.run(chest, 8);
        GatherRun.GatherAction a = seeding(w, run);
        assertTrue(a.never.contains(own));
        until(w, a, 20, () -> !a.seeding);
        assertTrue(GatherBaritone.mining());
        assertTrue(GatherWorld.leftOut().contains(own), "Baritone may mine the base's own sand");
    }

    @Test
    void sandUnderWaterAtTheSeedMapsPlaceIsLeftOutToo() {
        GatherWorld w = new GatherWorld(AT);
        BlockPos there = AT.offset(400, 0, 0), wet = there.offset(6, -3, 0), dry = there.offset(20, -1, 0);
        w.block(wet, Blocks.SAND);
        w.block(wet.above(), Blocks.WATER);
        w.block(dry, Blocks.SAND);
        GatherRun.GatherAction a = seeding(w, w.run(null, 0), new SeedMap.Spot(there.getX(), there.getZ(), "desert", 400));
        until(w, a, 20, GatherBaritone::walking);
        w.put(there);
        until(w, a, 20 * 5, () -> !a.seeding);
        assertTrue(GatherBaritone.mining());
        assertFalse(GatherWorld.leftOut().contains(dry));
        assertTrue(GatherWorld.leftOut().contains(wet), "Baritone goes for the sand under water");
    }

    @Test
    void sandDeepInAPileUnderWaterIsLeftOutWithIt() {
        GatherWorld w = new GatherWorld(AT);
        BlockPos there = AT.offset(400, 0, 0), bottom = there.offset(6, -4, 0), beach = there.offset(20, -3, 0);
        for (int y = 0; y < 3; y++) { w.block(bottom.above(y), Blocks.SAND); w.block(beach.above(y), Blocks.SAND); }
        w.block(bottom.above(3), Blocks.WATER);
        GatherRun.GatherAction a = seeding(w, w.run(null, 0), new SeedMap.Spot(there.getX(), there.getZ(), "desert", 400));
        until(w, a, 20, GatherBaritone::walking);
        w.put(there);
        until(w, a, 20 * 5, () -> !a.seeding);
        for (int y = 0; y < 3; y++) {
            assertTrue(GatherWorld.leftOut().contains(bottom.above(y)), "sand " + (2 - y) + " below the water's floor");
            assertFalse(GatherWorld.leftOut().contains(beach.above(y)), "dry sand left out");
        }
    }

    // ---- trunks

    @Test
    void aTrunkThatGaveLogsIsNotOutOfReach() {
        GatherWorld w = new GatherWorld(AT);
        BlockPos trunk = AT.offset(60, 0, 0);
        GatherRun.GatherAction a = w.run(null, 0).new GatherAction(GatherWorld.gather("oak_log", 8, "oak_log"));
        until(w, a, 5, () -> a.locating);
        a.treeQ = CompletableFuture.completedFuture(List.of(new TreeScan.Trunk(trunk, 60, 0, false)));
        until(w, a, 5, GatherBaritone::walking);
        w.block(trunk, Blocks.OAK_LOG);
        w.block(trunk.offset(20, 0, 0), Blocks.OAK_LOG);
        w.put(trunk.offset(1, 0, 0));
        until(w, a, 5, () -> !a.locating);
        w.player.getInventory().setItem(0, new ItemStack(Items.OAK_LOG, 4));   // (that tree's logs)
        int[] n = {0};
        // walking about for 90 s without another one: it looks for trees again
        until(w, a, 20 * 100, () -> { if (++n[0] % 200 == 0) w.put(trunk.offset(1 + n[0] / 200 % 2 * 8, 0, 0)); return a.locating; });
        assertEquals(2, a.scans);
        assertFalse(a.unreachable.contains(trunk), "the tree it took 4 logs from counts as out of reach, and every tree within 16 blocks of it");
    }
}
