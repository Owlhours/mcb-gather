package mcbc.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.Test;

/** The own walker on made-up client worlds ({@link WalkWorld}). */
class OwnWalkTest {
    static WalkWorld.Cells flat() { return (x, y, z) -> y <= 0 ? WalkWorld.STONE : WalkWorld.AIR; }

    /** Ticks until the walker stops by itself; -1 when it is still at it after max ticks. */
    static int run(WalkWorld w, int max) {
        for (int t = 1; t <= max; t++) { w.tick(); if (!OwnWalk.walking()) return t; }
        return -1;
    }

    /** (the stand-in for the game works: a plain walk arrives) */
    @Test void walksOnFlatGround() {
        WalkWorld w = new WalkWorld(flat(), 0.5, 1, 0.5);
        OwnWalk.walkNear(new BlockPos(12, 1, 5), 1);
        int t = run(w, 600);
        assertTrue(t > 0 && w.me.blockPosition().distSqr(new BlockPos(12, 1, 5)) <= 6, "stopped after " + t + " at " + w.me.blockPosition());
    }

    @Test void theNextWorldIsReadToo() {
        WalkWorld a = new WalkWorld(flat(), 0.5, 1, 0.5);
        OwnWalk.walkNear(new BlockPos(8, 1, 0), 1);
        assertTrue(run(a, 600) > 0);
        // the player leaves for another world (or dimension): flat ground at y 40 there
        WalkWorld b = new WalkWorld((x, y, z) -> y <= 40 ? WalkWorld.STONE : WalkWorld.AIR, 0.5, 41, 0.5, false);
        long failed = OwnWalk.failed;
        OwnWalk.walkNear(new BlockPos(12, 41, 0), 1);
        run(b, 600);
        assertEquals(0, OwnWalk.failed - failed, "plans without a leg on flat ground in the second world; the player is at " + b.me.blockPosition());
        assertTrue(b.me.blockPosition().distSqr(new BlockPos(12, 41, 0)) <= 6);
    }

    /** A chasm 4 wide across all of z: only a bridge leads over. */
    static WalkWorld.Cells chasm() { return (x, y, z) -> y <= 0 && !(x >= 3 && x <= 6) ? WalkWorld.STONE : WalkWorld.AIR; }

    @Test void bridgesWithBlocksFromTheHotbar() {
        WalkWorld w = new WalkWorld(chasm(), 0.5, 1, 0.5);
        w.me.inv.setItem(2, new ItemStack(Items.DIRT, 20));
        OwnWalk.walkNear(new BlockPos(10, 1, 0), 1);
        int t = run(w, 1200);
        assertTrue(t > 0 && w.me.getX() > 8, "after " + t + " at " + w.me.blockPosition());
    }

    @Test void bridgesWithBlocksFromThePackToo() {
        WalkWorld w = new WalkWorld(chasm(), 0.5, 1, 0.5);
        w.me.inv.setItem(20, new ItemStack(Items.DIRT, 20));   // (in the pack, not in the hotbar: the planner counts it, pillars swap it in)
        OwnWalk.walkNear(new BlockPos(10, 1, 0), 1);
        int t = run(w, 1200);
        assertTrue(t > 0 && w.me.getX() > 8, "after " + t + " at " + w.me.position() + ", " + w.placed + " blocks placed");
    }

    @Test void aRightAngleInTheLegIsWalkedWithoutAStall() {
        WalkWorld w = new WalkWorld(flat(), 0.5, 1, 0.5);
        long stalls = OwnWalk.stalls;
        OwnWalk.walkNear(new BlockPos(20, 1, 20), 1);
        int t = run(w, 1200);
        assertTrue(w.me.blockPosition().distSqr(new BlockPos(20, 1, 20)) <= 6, "at " + w.me.blockPosition());
        assertEquals(0, OwnWalk.stalls - stalls, "stalls (3 s each) on flat, open ground; " + t + " ticks for 40 blocks");
    }

    /** The run's action of the given kind, on a run that knows only its home. */
    private static Object action(WalkWorld w, BlockPos home, String kind) throws ReflectiveOperationException {
        GatherRun run = mcbc.TestClient.blank(GatherRun.class);
        run.home = home;
        var c = Class.forName("mcbc.gather.GatherRun$" + kind).getDeclaredConstructor(GatherRun.class);
        c.setAccessible(true);
        return c.newInstance(run);
    }

    /** Seconds until WalkToSite's own test for "there" (within 4 of home) holds; -1 when it does not in 40 s. */
    private static int walkToSite(double x, double z) throws ReflectiveOperationException {
        WalkWorld w = new WalkWorld(flat(), x, 1, z);
        BlockPos home = new BlockPos(0, 1, 0);
        Object a = action(w, home, "WalkToSite");
        var tick = a.getClass().getDeclaredMethod("tick", net.minecraft.client.Minecraft.class);
        tick.setAccessible(true);
        for (int t = 1; t <= 20 * 40; t++) {
            w.tick();
            if (Math.sqrt(w.me.blockPosition().distSqr(home)) <= 4) return t / 20;
            try { tick.invoke(a, w.mc); } catch (java.lang.reflect.InvocationTargetException e) { throw new IllegalStateException(e.getCause()); }
        }
        return -1;
    }

    @Test void theWalkToTheSiteGetsThereFromAnySide() throws Exception {
        java.util.List<String> stuck = new java.util.ArrayList<>();
        for (int k = 0; k < 24; k++) {
            double a = Math.PI / 12 * k, x = Math.floor(20 * Math.cos(a)) + 0.5, z = Math.floor(20 * Math.sin(a)) + 0.5;
            if (walkToSite(x, z) < 0) stuck.add(x + "," + z + " -> " + net.minecraft.client.Minecraft.getInstance().player.position());
        }
        assertEquals(java.util.List.of(), stuck, "home 0,1,0: from these places the walker stops for good further off than the 4 blocks the step wants");
    }

    @Test void nearMeansNearInHeightToo() {
        // home on the edge of a terrace 2 up; a step leads up to it 8 along the edge
        WalkWorld w = new WalkWorld((x, y, z) -> y <= 0 || x <= 0 && y <= 2 || x == 1 && z == 8 && y == 1 ? WalkWorld.STONE : WalkWorld.AIR, 12.5, 1, 0.5);
        BlockPos home = new BlockPos(0, 3, 0);
        OwnWalk.walkNear(home, 1);
        run(w, 1200);
        assertTrue(Math.abs(w.me.getBlockY() - 3) <= 1, "it stopped at " + w.me.blockPosition() + ", under the edge home is on; walkNear(home, 1) and GoHome's own test want a level within 1");
    }

    @Test void aClosedDoorIsOpenedOrWalkedAround() {
        // a room of planks on bedrock with one wooden door in its east wall: the player inside, the goal outside
        var planks = net.minecraft.world.level.block.Blocks.OAK_PLANKS.defaultBlockState();
        var door = net.minecraft.world.level.block.Blocks.OAK_DOOR.defaultBlockState().setValue(net.minecraft.world.level.block.DoorBlock.FACING, net.minecraft.core.Direction.EAST);
        var upper = door.setValue(net.minecraft.world.level.block.DoorBlock.HALF, net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER);
        for (boolean open : new boolean[] {true, false}) {
            WalkWorld w = new WalkWorld((x, y, z) -> y <= 0 ? net.minecraft.world.level.block.Blocks.BEDROCK.defaultBlockState()
                : x == 3 && z == 0 && y == 1 ? door.setValue(net.minecraft.world.level.block.DoorBlock.OPEN, open)
                : x == 3 && z == 0 && y == 2 ? upper.setValue(net.minecraft.world.level.block.DoorBlock.OPEN, open)
                : y <= 4 && Math.max(Math.abs(x), Math.abs(z)) <= 3 && (y == 4 || Math.max(Math.abs(x), Math.abs(z)) == 3) ? planks : WalkWorld.AIR, 0.5, 1, 0.5);
            OwnWalk.walkNear(new BlockPos(10, 1, 0), 1);
            int t = run(w, 1200);
            assertTrue(w.me.getX() > 8, "door open " + open + ": after " + t + " ticks at " + w.me.blockPosition());
        }
    }

    /** A ridge 5 high across the way, to be dug through. */
    static WalkWorld ridge() { return new WalkWorld((x, y, z) -> y <= 0 || x >= 3 && x <= 5 && y <= 6 ? WalkWorld.STONE : WalkWorld.AIR, 0.5, 1, 0.5); }

    @Test void theAttackKeyIsLetGoWhenItIsThrownOffTheLeg() {
        WalkWorld w = ridge();
        OwnWalk.walkNear(new BlockPos(10, 1, 0), 1);
        for (int t = 0; t < 200 && !w.mc.options.keyAttack.isDown(); t++) w.tick();
        assertTrue(w.mc.options.keyAttack.isDown(), "it digs into the ridge");
        // a blast throws it back 6 blocks; it is still in the air
        w.at(w.me.getX() - 6, 3.4, 0.5);
        w.me.ground = false;
        for (int t = 0; t < 5; t++) OwnWalk.tick(w.mc);
        assertFalse(w.mc.options.keyAttack.isDown(), "attack still held in the air, 6 blocks from the block it dug (aim target " + AimFree.digTarget + ")");
    }

    @Test void aBlockThatDoesNotBreakEndsTheWalk() {
        WalkWorld w = ridge();   // (nothing breaks in this world: a protected spot, a lagging server)
        OwnWalk.walkNear(new BlockPos(10, 1, 0), 1);
        int t = run(w, 20 * 420);
        assertTrue(t > 0, "seven minutes later it still digs at " + AimFree.digTarget + " from " + w.me.blockPosition());
    }

    @Test void theBuildsOwnWallsAreNotDug() {
        // a build that stands half done: a ring of oak logs, 3 high, in the run's box; the player inside it
        var log = net.minecraft.world.level.block.Blocks.OAK_LOG.defaultBlockState();
        WalkWorld w = new WalkWorld((x, y, z) -> y <= 0 ? net.minecraft.world.level.block.Blocks.BEDROCK.defaultBlockState()
            : y <= 3 && Math.max(Math.abs(x), Math.abs(z)) == 3 ? log : WalkWorld.AIR, 0.5, 1, 0.5);
        char[] ids = new char[7 * 3 * 7];
        mcb.schem.Schem s = new mcb.schem.Schem(7, 3, 7, ids);
        for (int y = 0; y < 3; y++) for (int z = 0; z < 7; z++) for (int x = 0; x < 7; x++)
            if (Math.max(Math.abs(x - 3), Math.abs(z - 3)) == 3) ids[s.index(x, y, z)] = (char) net.minecraft.world.level.block.Block.getId(log);
        GatherRun run = mcbc.TestClient.blank(GatherRun.class);
        mcbc.TestClient.set(run, "schem", s);
        mcbc.TestClient.set(run, "origin", new BlockPos(-3, 1, -3));
        GatherRun.current = run;
        try {
            OwnWalk.walkNear(new BlockPos(10, 1, 0), 1);
            for (int t = 0; t < 300 && AimFree.digTarget == null; t++) w.tick();
            assertEquals(null, AimFree.digTarget, "it breaks a log of the build");
        } finally { OwnWalk.cancel(); GatherRun.current = null; }
    }

    @Test void fleeingLavaInATunnelMovesAway() {
        // a tunnel along x under a hill (its top 28 above); lava at the player's west side
        var lava = net.minecraft.world.level.block.Blocks.LAVA.defaultBlockState();
        WalkWorld w = new WalkWorld((x, y, z) -> y >= 1 && y <= 2 && z == 0 && Math.abs(x) <= 30 ? (x == -1 && y == 1 ? lava : WalkWorld.AIR) : y <= 28 ? WalkWorld.STONE : WalkWorld.AIR, 0.5, 1, 0.5);
        GatherWalk.runAwayFrom(new BlockPos(-1, 1, 0), 10);
        for (int t = 0; t < 200 && OwnWalk.walking(); t++) w.tick();
        assertTrue(w.me.getX() > 3, "ten seconds later it stands at " + w.me.blockPosition() + ", digging at " + AimFree.digTarget);
    }

    /** GoHome, played with a build that needs 20 stone and whose temporary blocks are 32 of {@code temp}; every way home puts down 5 of {@code used}. The rounds until the build starts, 21 = not in 20. */
    private static int roundsHome(net.minecraft.world.item.Item temp, net.minecraft.world.item.Item used) throws Exception {
        String[] why = new String[1];
        var client = mcbc.TestClient.install(true);
        var conn = mcbc.TestClient.blank(net.minecraft.client.multiplayer.ClientPacketListener.class);
        mcbc.TestClient.set(conn, "enabledFeatures", mcbc.TestServer.get().getWorldData().enabledFeatures());
        mcbc.TestClient.set(conn, "fuelValues", mcbc.TestServer.get().fuelValues());
        mcbc.TestClient.set(client.level, "connection", conn);
        GameFacts facts = GameFacts.read(client, why);   // the game's own recipes
        assertTrue(facts != null, why[0]);
        BlockPos home = new BlockPos(0, 1, 0), box = new BlockPos(100, 1, 0);
        var goal = new java.util.LinkedHashMap<String, Integer>(java.util.Map.of("stone", 20, GameFacts.id(temp), 32));
        var make = GatherRun.class.getDeclaredConstructors()[0];
        make.setAccessible(true);
        GatherRun run = (GatherRun) make.newInstance("test", new mcb.schem.Schem(1, 1, 1, new char[1]), box, home, goal, new java.util.LinkedHashMap<String, String>(), facts, null);
        run.temp = new mcb.gather.TempBlocks(java.util.List.of(GameFacts.id(temp)), 32, n -> { });
        WalkWorld w = new WalkWorld(flat(), 0.5, 1, 0.5);
        w.level.put.put(new BlockPos(3, 1, 0), net.minecraft.world.level.block.Blocks.CRAFTING_TABLE.defaultBlockState());
        w.level.put.put(new BlockPos(3, 1, 1), net.minecraft.world.level.block.Blocks.FURNACE.defaultBlockState());
        var kinds = OwnWalk.class.getDeclaredField("placedKinds");
        kinds.setAccessible(true);
        @SuppressWarnings("unchecked") var put = (java.util.Map<String, Integer>) kinds.get(null);
        var c = Class.forName("mcbc.gather.GatherRun$GoHome").getDeclaredConstructor(GatherRun.class);
        c.setAccessible(true);
        for (int round = 1; round <= 20; round++) {
            // gathered: everything the goal asks for now
            w.me.inv.setItem(0, new ItemStack(temp, goal.get(GameFacts.id(temp))));
            w.me.inv.setItem(1, new ItemStack(Items.STONE, goal.get("stone")));
            w.me.inv.setItem(2, new ItemStack(Items.STONE_PICKAXE));
            w.me.inv.setItem(3, new ItemStack(Items.COAL, 16));
            Object a = c.newInstance(run);
            var tick = a.getClass().getDeclaredMethod("tick", net.minecraft.client.Minecraft.class);
            tick.setAccessible(true);
            Object r = tick.invoke(a, w.mc);
            // the way home
            w.me.inv.getItem(used == temp ? 0 : 1).shrink(5);
            put.merge(GameFacts.id(used), 5, Integer::sum);
            try { for (int t = 0; t < 40 && r == null; t++) r = tick.invoke(a, w.mc); }
            catch (java.lang.reflect.InvocationTargetException e) {   // (startBuild, which this made-up client cannot do)
                if (java.util.Arrays.stream(e.getCause().getStackTrace()).anyMatch(f -> f.getMethodName().equals("startBuild"))) return round;
                throw e;
            }
            if (!GatherRun.OK.equals(r)) return round;
        }
        return 21;
    }

    @Test void stoneTheWayHomeTookIsGatheredOnTopToo() throws Exception {
        assertEquals(2, roundsHome(Items.DIRT, Items.DIRT), "dirt used on the way home: short once, then built");
        // no dirt near: cobblestone is the temporary kind, and once it is used up the walker's pillars take the build's stone
        int n = roundsHome(Items.COBBLESTONE, Items.STONE);
        assertTrue(n <= 3, "stone used on the way home: after " + (n - 1) + " ways home the build has not started");
    }

    @Test void aStartOnTheEdgeOfALedge() {
        // high ground (floor 10) up to x = 0, a sheer drop of 10 beyond; the player stands on the edge, its middle over the next column
        WalkWorld.Cells c = (x, y, z) -> y <= 0 || x <= 0 && y <= 10 ? WalkWorld.STONE : WalkWorld.AIR;
        WalkWorld in = new WalkWorld(c, 0.8, 11, 0.5);
        OwnWalk.walkNear(new BlockPos(-10, 11, 0), 1);
        run(in, 600);
        assertTrue(in.me.getX() < -8, "from the middle of the last block: at " + in.me.blockPosition());
        WalkWorld w = new WalkWorld(c, 1.2, 11, 0.5);
        long failed = OwnWalk.failed;
        OwnWalk.walkNear(new BlockPos(-10, 11, 0), 1);
        for (int t = 0; t < 600 && OwnWalk.walking() && OwnWalk.failed == failed; t++) w.tick();
        assertEquals(0, OwnWalk.failed - failed, "plans without a leg from the edge (x 1.2, held up by the block at x 0)");
    }

    private static net.minecraft.world.level.block.state.BlockState stair() {
        return net.minecraft.world.level.block.Blocks.OAK_STAIRS.defaultBlockState().setValue(net.minecraft.world.level.block.StairBlock.FACING, net.minecraft.core.Direction.EAST);
    }

    @Test void aStartOnAStair() {
        WalkWorld w = new WalkWorld((x, y, z) -> y <= 0 ? WalkWorld.STONE : x == 0 && z == 0 && y == 1 ? stair() : WalkWorld.AIR, 0.7, 2, 0.5);
        long failed = OwnWalk.failed;
        OwnWalk.walkNear(new BlockPos(-10, 1, 0), 1);
        for (int t = 0; t < 600 && OwnWalk.walking() && OwnWalk.failed == failed; t++) w.tick();
        assertEquals(0, OwnWalk.failed - failed, "plans without a leg from the top of a stair");
    }

    @Test void aStaircaseIsWalkedUp() {
        // a floor 3 up from x = 5 on (bedrock), three stairs leading to it, the only way
        var hard = net.minecraft.world.level.block.Blocks.BEDROCK.defaultBlockState();
        WalkWorld w = new WalkWorld((x, y, z) -> y <= 0 || x >= 5 && y <= 3 ? hard : z == 0 && x >= 2 && x <= 4 && y == x - 1 ? stair() : z == 0 && x >= 2 && x <= 4 && y < x - 1 ? hard : WalkWorld.AIR, 0.5, 1, 0.5);
        OwnWalk.walkNear(new BlockPos(9, 4, 0), 1);
        run(w, 1200);
        assertTrue(w.me.getX() > 7, "it stands at " + w.me.blockPosition());
    }
}
