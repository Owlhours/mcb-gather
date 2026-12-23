package mcbc.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.Map;
import mcb.build.StateInfo;
import mcb.schem.Schem;
import mcbc.TestClient;
import mcbc.TestLevel;
import mcbc.TestServer;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The walk back to the build site (GatherRun.GoHome), driven tick by tick on a world made of a few blocks, with the test
 * moving the player where Baritone would. A run that arrives with everything ends with {@link #ARRIVED} here: a build is
 * said to be running already, so the hand-off stops at that.
 */
class GoHomeTest {
    static final String ARRIVED = "gathered everything, but the build did not start: a build is running";

    Minecraft mc;
    TestLevel world;
    FakeBaritone baritone;

    @BeforeAll
    static void server() { TestServer.get(); mcb.mc.BlockFacts.install(); StateInfo.init(); }

    @BeforeEach
    void client() throws Exception {
        mc = TestClient.install(true);
        world = TestLevel.install(mc);
        baritone = FakeBaritone.install();
        TestClient.set(Class.forName("mcbc.Driver"), null, "job", TestClient.blank(Class.forName("mcbc.Job")));
    }

    /** A run for a box of stone sx x 1 x sz at that origin that needs 32 dirt and nothing else, starting from home. */
    GatherRun run(BlockPos origin, int sx, int sz, BlockPos home) throws Exception {
        char[] ids = new char[sx * sz];
        java.util.Arrays.fill(ids, (char) StateInfo.defaultState("stone"));
        String[] why = new String[1];
        GameFacts facts = GameFacts.read(mc, why);
        assertNull(why[0]);
        var c = GatherRun.class.getDeclaredConstructor(String.class, Schem.class, BlockPos.class, BlockPos.class, Map.class, Map.class, GameFacts.class, Storage.class);
        c.setAccessible(true);
        GatherRun r = c.newInstance("t", new Schem(sx, 1, sz, ids), origin, home, new LinkedHashMap<>(Map.of("dirt", 32)), new LinkedHashMap<>(), facts, null);
        r.startMs = System.currentTimeMillis();
        return r;
    }

    /** The run's walk home, as the run starts one each time nothing is missing. */
    final class Walk {
        final Object action;
        final Method tick;

        Walk(GatherRun r) throws Exception {
            Class<?> k = Class.forName("mcbc.gather.GatherRun$GoHome");
            var c = k.getDeclaredConstructor(GatherRun.class);
            c.setAccessible(true);
            action = c.newInstance(r);
            tick = k.getDeclaredMethod("tick", Minecraft.class);
            tick.setAccessible(true);
        }

        String tick() throws Exception {
            try { return (String) tick.invoke(action, mc); } catch (InvocationTargetException e) { throw new AssertionError(e.getCause()); }
        }

        /** Up to n ticks; the first answer, or null. */
        String ticks(int n) throws Exception {
            for (int i = 0; i < n; i++) { String s = tick(); if (s != null) return s; }
            return null;
        }
    }

    void floor(Block b, int y, int x0, int z0, int x1, int z1) {
        for (int x = x0; x <= x1; x++) for (int z = z0; z <= z1; z++) world.put(b, x, y, z);
    }

    void stand(double x, double y, double z) { TestLevel.stand(mc.player, x, y, z); }

    void dirt(int n) { TestLevel.carry(mc.player, Items.DIRT, n); }

    @Test
    void arrivesOnStone() throws Exception {
        floor(Blocks.STONE, 63, 0, 0, 20, 20);
        GatherRun r = run(new BlockPos(10, 64, 10), 1, 1, new BlockPos(8, 64, 10));
        dirt(32);
        stand(0.5, 64, 10.5);
        Walk w = new Walk(r);
        assertNull(w.ticks(20));
        assertTrue(baritone.goal != null, "walking");
        stand(8.5, 64, 10.5);
        assertEquals(ARRIVED, w.ticks(20));
    }

    /** On soul sand a player stands 1/8 below the top of the cell: Baritone counts it as being in the cell above. */
    @Test
    void arrivesOnSoulSand() throws Exception {
        floor(Blocks.SOUL_SAND, 63, 0, 0, 20, 20);
        GatherRun r = run(new BlockPos(10, 64, 10), 1, 1, new BlockPos(8, 64, 10));
        dirt(32);
        stand(0.5, 63.875, 10.5);
        Walk w = new Walk(r);
        String s = null;
        for (int i = 0; i < 20 * 400 && s == null; i++) {
            s = w.tick();
            // Baritone gets to whatever cell it is sent to, and is done
            if (s == null && i % 20 == 19 && baritone.goal != null) { stand(r.home.getX() + 0.5, 63.875, r.home.getZ() + 0.5); baritone.goal = null; }
        }
        assertEquals(ARRIVED, s);
    }

    /** Baritone does not walk on mud, so home is not moved onto it while there is another cell. */
    @Test
    void homeIsNotMovedOntoMud() throws Exception {
        floor(Blocks.MUD, 63, 0, 0, 20, 20);
        floor(Blocks.STONE, 63, 7, 0, 7, 20);   // (3 out from the box: where the run said to start from)
        floor(Blocks.STONE, 63, 9, 9, 9, 11);   // (right beside the box)
        GatherRun r = run(new BlockPos(10, 64, 10), 1, 1, new BlockPos(7, 64, 10));
        dirt(32);
        stand(0.5, 64, 10.5);
        new Walk(r).tick();
        Block under = world.getBlockState(r.home.below()).getBlock();
        assertFalse(under == Blocks.MUD, "home " + r.home + " is on " + under);
    }

    /** Home is looked at again near the site, whichever side of a wide box the bot comes from. */
    @Test
    void homeIsReadAgainOnTheFarSideOfAWideBox() throws Exception {
        BlockPos east = new BlockPos(51, 64, 30);
        floor(Blocks.STONE, 63, 45, 0, 80, 60);
        GatherRun r = run(new BlockPos(10, 64, 10), 40, 40, east);
        world.put(Blocks.STONE, 51, 64, 30).put(Blocks.STONE, 51, 65, 30);   // (no room there any more)
        dirt(32);
        stand(60.5, 64, 30.5);
        new Walk(r).ticks(20);
        assertTrue(GatherRun.standable(world, r.home), "home " + r.home + " is " + world.getBlockState(r.home));
    }

    /** A walk that is still getting closer is not stopped by the deadline, also when home was moved on the way. */
    @Test
    void theDeadlineLeavesAWalkToAMovedHomeAlone() throws Exception {
        // a wide box with two cells to stand on: one on a ledge 3 up on the west side, one on the east side
        BlockPos west = new BlockPos(8, 64, 30), east = new BlockPos(51, 64, 30);
        world.put(Blocks.STONE, 8, 63, 30).put(Blocks.STONE, 51, 63, 30);
        GatherRun r = run(new BlockPos(10, 64, 10), 40, 40, west);
        dirt(32);
        Walk w = new Walk(r);
        double x = -15;
        String s = null;
        // slowly to the foot of the ledge (175 s)
        for (int i = 0; i < 3500 && s == null; i++) { x += 23.5 / 3500; stand(x, 61, 30.5); s = w.tick(); }
        // it can't get up there; the run picks the other cell
        for (int i = 0; i < 900 && s == null && r.home.equals(west); i++) s = w.tick();
        assertNull(s);
        assertEquals(east, r.home);
        // and gets to that one in 40 s, closer all the time
        double from = Math.hypot(8 - 51, 3);
        for (int i = 1; i <= 800 && s == null; i++) {
            stand(8.5 + 43 * i / 800.0, i < 700 ? 61 : 64, 30.5);
            double d = Math.sqrt(mc.player.blockPosition().distSqr(east));
            s = w.tick();
            if (s != null && !s.equals(ARRIVED)) assertEquals(ARRIVED, s, "stopped " + d + " from home (" + from + " when it set out for it)");
        }
        if (s == null) s = w.ticks(20);
        assertEquals(ARRIVED, s);
    }

    /** Going back for the pillar's blocks ends the walk home: Baritone is not left walking there during the next step. */
    @Test
    void goingBackForThePillarsBlocksStopsTheWalk() throws Exception {
        floor(Blocks.STONE, 67, -40, 0, 20, 20);
        GatherRun r = run(new BlockPos(10, 70, 10), 1, 1, new BlockPos(8, 68, 10));
        dirt(32);
        stand(-30.5, 68, 10.5);
        Walk w = new Walk(r);
        assertNull(w.ticks(20));
        stand(-5.5, 68, 10.5);
        assertEquals("ok", w.ticks(20));
        assertTrue(r.goal.get("dirt") > 32, "the pillar's dirt is in the goal: " + r.goal);
        assertNull(baritone.goal, "Baritone still walks to " + baritone.goal);
    }

    /** One walk home by a bot that ends up on the raised cell with that much dirt left. */
    String upWith(GatherRun r, int left) throws Exception {
        stand(8.5, 68, 12.5);
        dirt(r.goal.get("dirt"));
        Walk w = new Walk(r);
        String s = w.ticks(20 * 25);
        if (s != null) return s;
        stand(r.home.getX() + 0.5, r.home.getY(), r.home.getZ() + 0.5);
        dirt(left);
        return w.ticks(40);
    }

    /** A pillar home that came back short twice is given up for the home the run had before it. */
    @Test
    void aPillarGivenUpGivesTheOldHomeBack() throws Exception {
        floor(Blocks.STONE, 67, 0, 0, 20, 20);
        BlockPos old = new BlockPos(8, 68, 10);   // (beside the box, 2 below its floor: where the player stood)
        GatherRun r = run(new BlockPos(10, 70, 10), 1, 1, old);
        dirt(32);
        stand(8.5, 68, 12.5);
        assertEquals("ok", new Walk(r).ticks(20));   // (more dirt first, for the pillar)
        assertEquals("ok", upWith(r, 10));
        assertTrue(r.raise);
        assertEquals("ok", upWith(r, 10));
        assertTrue(r.noRaise, "given up");
        dirt(r.goal.get("dirt"));
        new Walk(r).tick();
        assertEquals(old, r.home);
    }

    /** A run for a box hanging 12 up in the air, no home on the ground, that has given its pillar up. */
    GatherRun givenUp() throws Exception {
        floor(Blocks.STONE, 67, 0, 0, 20, 20);
        GatherRun r = run(new BlockPos(10, 80, 10), 1, 1, new BlockPos(8, 80, 10));
        dirt(32);
        stand(8.5, 68, 12.5);
        assertEquals("ok", new Walk(r).ticks(20));
        assertEquals("ok", upWith(r, 10));
        assertEquals("ok", upWith(r, 10));
        assertTrue(r.noRaise, "given up");
        return r;
    }

    /** The climb took no more than the blocks gathered for it: the build has all it needs. */
    @Test
    void theClimbsOwnBlocksAreNotGatheredAgain() throws Exception {
        GatherRun r = givenUp();
        String s = "ok";
        int n = 0;
        while ("ok".equals(s) && n < 20) { s = upWith(r, r.goal.get("dirt") - 12); n++; }
        assertEquals(ARRIVED, s, "after " + n + " climbs with " + (r.goal.get("dirt") - 12) + " dirt left (the build takes 32)");
    }

    /** A run that comes up short every time ends. */
    @Test
    void aRunThatAlwaysComesUpShortEnds() throws Exception {
        GatherRun r = givenUp();
        String s = "ok";
        int n = 0;
        while ("ok".equals(s) && n < 20) { s = upWith(r, 10); n++; }
        assertFalse("ok".equals(s), "still at it after " + n + " more climbs");
    }

    /** A block the build itself is made of is no "block of the pillar", also when it could serve as one. */
    @Test
    void aBuildBlockThatIsShortIsGathered() throws Exception {
        GatherRun r = givenUp();
        r.goal.put("cobblestone", 20);
        int all = r.goal.get("dirt");
        stand(8.5, 68, 12.5);
        TestLevel.carry(mc.player, Items.DIRT, all);
        mc.player.getInventory().setItem(20, new ItemStack(Items.COBBLESTONE, 20));
        mc.player.getInventory().setItem(21, new ItemStack(Items.STONE_PICKAXE));   // (else the plan makes one first)
        Walk w = new Walk(r);
        assertNull(w.ticks(20 * 25));
        stand(r.home.getX() + 0.5, r.home.getY(), r.home.getZ() + 0.5);
        mc.player.getInventory().setItem(20, new ItemStack(Items.COBBLESTONE, 19));
        assertEquals("ok", w.ticks(40), "1 cobblestone short: gathered, not built without");
    }

    /** Mud all round the box: home stays on the firm ground a block further out. */
    @Test
    void aGoodHomeIsKeptWhenTheCellsBesideTheBoxAreMud() throws Exception {
        floor(Blocks.MUD, 63, 0, 0, 20, 20);
        floor(Blocks.STONE, 63, 7, 0, 7, 20);
        BlockPos good = new BlockPos(7, 64, 10);
        GatherRun r = run(new BlockPos(10, 64, 10), 1, 1, good);
        dirt(32);
        stand(0.5, 64, 10.5);
        assertNull(new Walk(r).tick());
        assertEquals(good, r.home);
        assertFalse(r.raise, "no pillar needed");
    }

    /** A pillar home is not a cell on mud either (Baritone does not stand there). */
    @Test
    void homeIsNotRaisedOnMud() throws Exception {
        floor(Blocks.MUD, 63, 0, 0, 20, 20);
        world.put(Blocks.STONE, 11, 62, 8).put(Blocks.AIR, 11, 63, 8);   // (a hole in the mud: a block goes in)
        BlockPos home = GatherRun.raiseHome(world, new BlockPos(7, 64, 10), run(new BlockPos(10, 64, 10), 1, 1, new BlockPos(7, 64, 10)).schem, new BlockPos(10, 64, 10));
        assertEquals(new BlockPos(11, 64, 8), home);
    }

    /** Something that can't be got any more is lost on the way home: the build is not started without it. */
    @Test
    void anItemLostOnTheWayThatCannotBeGotEndsTheRun() throws Exception {
        floor(Blocks.STONE, 63, 0, 0, 20, 20);
        GatherRun r = run(new BlockPos(10, 64, 10), 1, 1, new BlockPos(8, 64, 10));
        r.goal.put("sponge", 1);
        dirt(32);
        stand(8.5, 64, 10.5);
        String s = new Walk(r).ticks(20);
        assertTrue(s != null && s.contains("can't get 1 sponge"), s);
    }
}
