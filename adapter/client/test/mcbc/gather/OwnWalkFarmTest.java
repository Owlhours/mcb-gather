package mcbc.gather;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import mcb.bot.Nav;
import mcb.bot.WalkPlan;
import mcb.gather.Cell;
import mcb.gather.Farm;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A named sugar cane farm: protected from a gathering run, harvested down to its bottom blocks. (Named OwnWalk* for the run of the
 * tests with the own walker on, which the harvest needs.) The world is that of sugarcane-world.pre, 80 lower.
 */
class OwnWalkFarmTest {
    @TempDir Path dir;

    @AfterEach void forget() {
        if (FarmRun.current != null) FarmRun.stop(net.minecraft.client.Minecraft.getInstance(), "test over");
        BaseGuard.clear();
        OwnWalk.handsOff = false;
        FarmStore.load(dir.resolve("none"));
    }

    /** A drop as the client sees it, lying still. */
    static final class Drop extends ItemEntity {
        boolean wet;
        int age, id;
        private Drop() { super(null, 0, 0, 0, ItemStack.EMPTY); }
        @Override public ItemStack getItem() { return new ItemStack(Items.SUGAR_CANE); }
        @Override public boolean onGround() { return !wet; }
        @Override public boolean isInWater() { return wet; }
        @Override public int getId() { return id; }
        static Drop at(double x, double y, double z, boolean wet, int id) {
            Drop d = Client.make(Drop.class);
            d.wet = wet; d.id = id;
            Client.set(Entity.class, "position", d, new Vec3(x, y, z));
            Client.set(Entity.class, "blockPosition", d, BlockPos.containing(x, y, z));
            Client.set(Entity.class, "bb", d, new AABB(x - 0.125, y, z - 0.125, x + 0.125, y + 0.25, z + 0.125));
            return d;
        }
    }

    private static final Farm ROW = Farm.of("row", Farm.CANE, new Cell(0, 70, 0), new Cell(23, 73, 1));

    private static void put(Client c, int x, int y, int z, net.minecraft.world.level.block.Block b) {
        c.level.blocks.put(new BlockPos(x, y, z), b.defaultBlockState());
    }

    private static boolean cane(Client c, int x, int y, int z) {
        return c.level.getBlockState(new BlockPos(x, y, z)).is(Blocks.SUGAR_CANE);
    }

    /** The test's world: 24 plants, 8 each of height 1, 2 and 3; the player on the stone floor before them. */
    private static Client world() {
        Client c = new Client();
        for (int x = -4; x <= 27; x++) for (int z = -5; z <= 4; z++) put(c, x, 69, z, Blocks.STONE);
        for (int x = -1; x <= 24; x++) put(c, x, 70, 2, Blocks.STONE);
        put(c, -1, 70, 1, Blocks.STONE);
        put(c, 24, 70, 1, Blocks.STONE);
        for (int x = 0; x < 24; x++) {
            put(c, x, 70, 0, Blocks.SAND);
            put(c, x, 70, 1, Blocks.WATER);
            for (int i = 0; i <= x / 8; i++) put(c, x, 71 + i, 0, Blocks.SUGAR_CANE);
        }
        c.me.at(new BlockPos(12, 70, -3));
        return c;
    }

    /** A server to be on, so the farms have a world to belong to. */
    private void name(Client c) {
        var conn = Client.make(net.minecraft.client.multiplayer.ClientPacketListener.class);
        Client.set(net.minecraft.client.multiplayer.ClientCommonPacketListenerImpl.class, "serverData", conn,
            new net.minecraft.client.multiplayer.ServerData("t", "farm.example", net.minecraft.client.multiplayer.ServerData.Type.OTHER));
        Client.set(net.minecraft.client.player.LocalPlayer.class, "connection", c.me, conn);
        Client.set(net.minecraft.world.level.Level.class, "dimension", c.level, net.minecraft.world.level.Level.OVERWORLD);
        FarmStore.load(dir);
    }

    @Test void farmsAreKeptPerWorldAndSaved() {
        Client c = world();
        name(c);
        assertNull(FarmStore.add(ROW));
        assertNull(FarmStore.add(ROW), "the same again");
        assertNotNull(FarmStore.add(Farm.of("row", Farm.CANE, new Cell(0, 0, 0), new Cell(1, 1, 1))), "another box under a name in use");
        FarmStore.load(dir);
        assertEquals(List.of(ROW), FarmStore.here());
        Client.set(net.minecraft.world.level.Level.class, "dimension", c.level, net.minecraft.world.level.Level.NETHER);
        assertEquals(List.of(), FarmStore.here(), "another dimension");
        Client.set(net.minecraft.world.level.Level.class, "dimension", c.level, net.minecraft.world.level.Level.OVERWORLD);
        assertNull(FarmStore.remove("row"));
        assertNotNull(FarmStore.remove("row"));
        FarmStore.load(dir);
        assertEquals(List.of(), FarmStore.here());
    }

    @Test void aGatheringRunKeepsOffTheFarm() {
        Client c = world();
        name(c);
        assertNull(FarmStore.add(ROW));
        put(c, 5, 73, 1, Blocks.DIRT);
        put(c, 40, 70, 0, Blocks.DIRT);
        GatherRun r = c.run(new BlockPos(12, 70, -3), Map.of("stone", 1), null, Client.facts());
        r.start(c.mc);
        BlockPos in = new BlockPos(5, 73, 1), bottom = new BlockPos(5, 71, 0), out = new BlockPos(40, 70, 0);
        assertFalse(BaseGuard.allowsBreak(in));
        assertFalse(BaseGuard.allowsBreak(new BlockPos(20, 72, 0)), "nothing of the farm, harvestable or not");
        assertFalse(BaseGuard.allowsBreak(bottom));
        assertTrue(BaseGuard.wouldRefuse(in));
        assertTrue(BaseGuard.allowsBreak(out));
        assertFalse(GatherRules.mayBreak(5, 73, 1), "the walker's digging");
        assertTrue(GatherRules.mayBreak(40, 70, 0));
        assertFalse(BaseGuard.active().placeOk(new BlockPos(5, 74 - 1, 0)), "the walker's pillars, under the open sky too");
        assertFalse(BaseGuard.active().placeOk(new BlockPos(5, 70, -1)), "nor right beside it");
        assertTrue(BaseGuard.active().placeOk(new BlockPos(5, 70, -3)));
        c.me.getInventory().setItem(0, new ItemStack(Items.COBBLESTONE));
        assertFalse(BaseGuard.allowsUse(c.me, InteractionHand.MAIN_HAND, new BlockHitResult(Vec3.atCenterOf(in), Direction.UP, in.below(), false)));
        Object gather = Client.action(r, "GatherAction", new mcb.gather.Step.Gather("sugar_cane", 1, new mcb.gather.Source("sugar_cane", List.of("sugar_cane"), List.of(), 1)));
        assertNotNull(gather);
        assertEquals(48, ((java.util.Set<?>) call(gather, "baseBlocks", c)).size(), "every cane of the farm is left out of mining");
        r.stop(c.mc, "test");
        assertTrue(BaseGuard.allowsBreak(in), "the run is over");
    }

    /** A box round the canes alone: the sand, what is under it and the water's wall are kept all the same. */
    @Test void whatHoldsTheCanesUpIsKept() {
        Client c = world();
        name(c);
        Farm canes = Farm.of("row", Farm.CANE, new Cell(0, 71, 0), new Cell(23, 73, 0));
        assertNull(FarmStore.add(canes));
        GatherRun r = c.run(new BlockPos(12, 70, -5), Map.of("stone", 1), null, Client.facts());
        r.start(c.mc);
        for (BlockPos p : List.of(new BlockPos(5, 70, 0), new BlockPos(5, 69, 0), new BlockPos(5, 70, 2), new BlockPos(5, 69, 1), new BlockPos(24, 70, 1))) {
            assertFalse(BaseGuard.allowsBreak(p), p.toShortString());
            assertFalse(GatherRules.mayBreak(p.getX(), p.getY(), p.getZ()), "the walker, " + p.toShortString());
        }
        assertTrue(BaseGuard.allowsBreak(new BlockPos(5, 69, -3)), "further off");
        r.stop(c.mc, "test");

        var schem = new mcb.schem.Schem(2, 2, 2, new char[8]);
        assertTrue(GatherRun.farmProblem(schem, new BlockPos(5, 70, 2)).contains("farm row"));
        assertNotNull(GatherRun.farmProblem(schem, new BlockPos(5, 67, -3)), "one corner in what is kept");
        assertNull(GatherRun.farmProblem(schem, new BlockPos(5, 70, 3)));
        assertNull(GatherRun.farmProblem(schem, new BlockPos(5, 66, 0)));

        if (!OwnWalk.ON) return;
        assertNull(FarmRun.start(c.mc, canes));
        assertFalse(BaseGuard.allowsBreak(new BlockPos(20, 70, 0)), "the harvest's exception is the named box: not the sand");
        assertFalse(BaseGuard.allowsBreak(new BlockPos(20, 71, 0)), "nor a bottom block");
        assertTrue(BaseGuard.allowsBreak(new BlockPos(20, 72, 0)));
    }

    private static Object call(Object o, String method, Client c) {
        try {
            var m = o.getClass().getDeclaredMethod(method, net.minecraft.client.Minecraft.class);
            m.setAccessible(true);
            return m.invoke(o, c.mc);
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }

    /** The real route search, as the harvest has it (no blocks to place, no digging): onto the sand through the canes, into the channel, out again. */
    @Test void theWalkerGetsToTheDropsWithoutBreakingOrPlacing() throws Exception {
        Client c = world();
        var m = OwnWalk.class.getDeclaredMethod("plan", net.minecraft.client.Minecraft.class);
        m.setAccessible(true);
        WalkPlan wp = (WalkPlan) m.invoke(null, c.mc);
        wp.blocks = 0; wp.mineRule = null; wp.clearBlocked(); wp.newGoal();
        int[][] legs = {{12, 70, -3, 12, 71, 0, -1}, {12, 71, 0, 3, 70, 1, -1}, {3, 70, 1, 20, 71, 0, -1}, {12, 70, -3, 23, 72, 0, 2}, {20, 70, 1, 12, 70, -3, -1}};
        for (int[] l : legs) {
            wp.invalidate();
            WalkPlan.Leg leg = wp.plan(l[0], l[1], l[2], l[3], l[4], l[5], l[6]);
            String what = l[0] + "," + l[1] + "," + l[2] + " to " + l[3] + "," + l[4] + "," + l[5];
            assertNotNull(leg, what);
            assertTrue(leg.arrives, what);
            for (int i = 1; i < leg.length; i++) assertTrue(leg.move[i] != Nav.MINE && leg.move[i] != Nav.PILLAR && leg.move[i] != Nav.BRIDGE, what + " move " + leg.move[i]);
        }
    }

    /** Runs the harvest with the player put where the walk goes, the drops picked up as the game does it (after 10 ticks, within a block). */
    private static List<BlockPos> harvest(Client c, int most) {
        List<Entity> drops = new ArrayList<>();
        c.level.entities = drops;
        List<BlockPos> breaks = new ArrayList<>();
        int[] ids = {0};
        c.hands.onBreak = p -> {
            breaks.add(p);
            // (the one broken and what stood on it: every third drop into the channel)
            for (BlockPos q = p; c.level.getBlockState(q).is(Blocks.SUGAR_CANE); q = q.above()) {
                c.level.blocks.put(q, Blocks.AIR.defaultBlockState());
                int id = ids[0]++;
                drops.add(id % 3 == 0 ? Drop.at(q.getX() + 0.5, 70.8, 1.5, true, id) : Drop.at(q.getX() + 0.5, 71, 0.5, false, id));
            }
        };
        for (int i = 0; i < most && FarmRun.current != null; i++) {
            FarmRun.tick(c.mc);
            FarmRun r = FarmRun.current;
            if (r == null) break;
            if (OwnWalk.walking() && r.goal instanceof Cell cell) c.me.at(new BlockPos(cell.x(), 70, -1));
            else if (OwnWalk.walking() && r.goal instanceof ItemEntity) c.me.at(r.goalAt);
            AABB reach = c.me.getBoundingBox().inflate(1, 0.5, 1);
            for (var it = drops.iterator(); it.hasNext(); ) {
                Drop d = (Drop) it.next();
                if (++d.age < 10 || !reach.intersects(d.getBoundingBox())) continue;
                if (c.me.getInventory().add(new ItemStack(Items.SUGAR_CANE))) it.remove();
            }
        }
        return breaks;
    }

    @Test void theHarvestTakesAllButTheBottomsAndStops() {
        org.junit.jupiter.api.Assumptions.assumeTrue(OwnWalk.ON);
        Client c = world();
        assertNull(FarmRun.start(c.mc, ROW));
        assertTrue(OwnWalk.handsOff);
        assertFalse(BaseGuard.allowsBreak(new BlockPos(20, 71, 0)), "a bottom block");
        assertFalse(BaseGuard.allowsBreak(new BlockPos(20, 70, 0)), "the sand");
        assertFalse(BaseGuard.allowsBreak(new BlockPos(40, 69, 0)), "outside the farm");
        assertTrue(BaseGuard.allowsBreak(new BlockPos(20, 72, 0)));
        List<BlockPos> breaks = harvest(c, 4000);
        assertNull(FarmRun.current, "it stops by itself");
        assertEquals(16, breaks.size());
        for (BlockPos p : breaks) assertEquals(72, p.getY());
        for (int x = 0; x < 24; x++) {
            assertTrue(cane(c, x, 71, 0), "bottom " + x);
            assertFalse(cane(c, x, 72, 0));
            assertFalse(cane(c, x, 73, 0));
        }
        assertTrue(c.me.said.contains("[MCB] farm row: harvested 24 sugar_cane"), c.me.said.toString());
        assertNull(BaseGuard.active());
        assertFalse(OwnWalk.handsOff);
        assertFalse(OwnWalk.walking());
        assertFalse(c.me.input instanceof mcbc.BotInput);
        var o = c.mc.options;
        for (var k : List.of(o.keyUp, o.keyDown, o.keyLeft, o.keyRight, o.keyJump, o.keyShift, o.keyAttack, o.keyUse)) assertFalse(k.isDown(), k.getName());
    }

    /** A screen the player opens (Esc) stands for their keys: both go through OwnerKeys (the keys are read from the window). */
    @Test void theOwnerTakesOverAndResumeCarriesOn() {
        org.junit.jupiter.api.Assumptions.assumeTrue(OwnWalk.ON);
        Client c = world();
        assertNull(FarmRun.start(c.mc, ROW));
        for (int i = 0; i < 6; i++) FarmRun.tick(c.mc);
        var gui = c.mc.gui;
        Client.set(net.minecraft.client.gui.Gui.class, "screen", gui, Client.make(net.minecraft.client.gui.screens.PauseScreen.class));
        FarmRun.tick(c.mc);
        assertTrue(FarmRun.paused());
        assertNull(BaseGuard.active(), "the player's hands are the player's");
        assertFalse(OwnWalk.walking());
        assertFalse(c.me.input instanceof mcbc.BotInput);
        Client.set(net.minecraft.client.gui.Gui.class, "screen", gui, null);
        FarmRun.resume(c.mc);
        assertFalse(FarmRun.paused());
        assertNotNull(BaseGuard.active());
        FarmRun.stop(c.mc, "/mcbc stop");
        assertFalse(FarmRun.active());
        assertNull(BaseGuard.active());
        assertTrue(c.me.said.stream().anyMatch(s -> s.startsWith("[MCB] farm row: harvest stopped: /mcbc stop")), c.me.said.toString());
    }

    @Test void aFarmItCannotGetToEndsTheRun() {
        org.junit.jupiter.api.Assumptions.assumeTrue(OwnWalk.ON);
        Client c = world();
        assertNull(FarmRun.start(c.mc, Farm.of("row", Farm.CANE, new Cell(0, 70, 0), new Cell(23, 73, 1))));
        c.me.at(new BlockPos(100, 64, 100));   // (nothing walks)
        for (int i = 0; i < 20000 && FarmRun.current != null; i++) FarmRun.tick(c.mc);
        assertNull(FarmRun.current);
        assertNull(BaseGuard.active());
        assertTrue(c.me.said.stream().anyMatch(s -> s.contains("can't get to the farm")), c.me.said.toString());
    }
}
