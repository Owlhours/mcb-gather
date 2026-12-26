package mcbc.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import baritone.api.BaritoneAPI;
import baritone.api.Settings;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import mcb.gather.NetherLimits;
import mcb.gather.PortalPlan;
import mcbc.TestClient;
import mcbc.TestServer;
import mcbc.TestWorld;
import mcbc.Keys;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.world.Difficulty;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Gathering in the Nether: from the closed shell to the gathering run, and back to the shell however that ends. Baritone is a fake that takes
 * orders ({@link FakeBaritone}); the world is the test server's with the portal and its shell in it, called the Nether.
 */
class NetherGatherTest {
    /** The portal: its frame along x, the tunnel out on the +z side of its first column; one stands at AT to close it. */
    static final PortalPlan PLAN = new PortalPlan(9, 79, 5, true);
    static final BlockPos AT = new BlockPos(8, 80, 8);

    Minecraft mc;
    FakeBaritone baritone;
    Settings s;
    NetherRun run;
    boolean parkour;
    List<Block> avoid;

    @BeforeAll static void once() {
        System.setProperty("mcbc.record", "off");
        TestServer.get();
        RunFixture.glass();   // (the block tables)
    }

    @BeforeEach void world() {
        mc = TestWorld.fresh(AT);
        baritone = FakeBaritone.install();
        s = BaritoneAPI.getSettings();
        for (BlockPos q : BlockPos.betweenClosed(AT.offset(-10, -1, -10), AT.offset(10, -1, 10))) TestWorld.put(q, Blocks.NETHERRACK.defaultBlockState());
        for (var e : PortalPlan.last(PLAN.shellStages(1, 1, true)).entrySet())
            TestWorld.put(pos(e.getKey()), (e.getValue() == PortalPlan.Want.AIR ? Blocks.AIR : Blocks.COBBLESTONE).defaultBlockState());
        for (PortalPlan.Cell c : PLAN.frameBox()) TestWorld.put(pos(c), (PLAN.portalCells().contains(c) ? Blocks.NETHER_PORTAL : Blocks.OBSIDIAN).defaultBlockState());
        TestClient.set(mc.level, "worldBorder", new net.minecraft.world.level.border.WorldBorder());
        difficulty(Difficulty.PEACEFUL);
        TestClient.set(mc.player.connection, "clientLoaded", true);
        dimension(Level.NETHER);
        carry(new ItemStack(Items.STONE_PICKAXE), new ItemStack(Items.COBBLESTONE, 64), new ItemStack(Items.DIRT, 20), new ItemStack(Items.FLINT_AND_STEEL));
        // (the user's own: they have to come back)
        s.allowParkour.value = parkour = true;
        avoid = s.blocksToAvoid.value;
    }

    @AfterEach void down() {
        if (NetherRun.current != null) NetherRun.current.stop(mc, "end of the test");
        NetherRun.last = null;
        held(k -> false);
        s.allowParkour.value = false;
        OwnWalk.cancel();
        RunFixture.end();
    }

    static BlockPos pos(PortalPlan.Cell c) { return new BlockPos(c.x(), c.y(), c.z()); }

    void difficulty(Difficulty d) { TestClient.set(mc.level, "clientLevelData", new net.minecraft.client.multiplayer.ClientLevel.ClientLevelData(d, false, false)); }

    void dimension(net.minecraft.resources.ResourceKey<Level> d) { TestClient.set(mc.level, "dimension", d); }

    void carry(ItemStack... st) { mc.player.getInventory().clearContent(); for (int i = 0; i < st.length; i++) mc.player.getInventory().setItem(i, st[i]); }

    static void held(Predicate<KeyMapping> p) { TestClient.set(Keys.class, null, "held", p); }

    void put(double x, double y, double z) { mc.player.setPos(x, y, z); mc.player.setOnGround(true); }

    /** A run that has just closed the shell and goes out for quartz. */
    void out(String item, int n) {
        held(k -> false);
        run = (NetherRun) TestWorld.make("mcbc.gather.NetherRun", NetherRun.Mode.GATHER);
        for (var e : Map.of("wants", new java.util.LinkedHashMap<>(Map.of(item, n)), "plan", PLAN, "home", PLAN, "stepSide", 1, "tunnelColumn", 1, "entries", 1, "phase", "securing").entrySet()) TestClient.set(run, e.getKey(), e.getValue());
        TestClient.set(run, "saved", GatherBaritone.Saved.apply(List.of()));
        GatherBaritone.neverBreak(List.of(Blocks.OBSIDIAN, Blocks.COBBLESTONE));
        GatherBaritone.avoidPortals(true);
        NetherRun.current = run;
        TestWorld.call(run, "goOut", mc);
    }

    void tick(int n) { for (int i = 0; i < n; i++) { GatherRun.tick(mc); NetherRun.tick(mc); } }

    String phase() { return (String) GatherRun.describe().get("phase"); }

    Object limits() { return TestWorld.get(TestWorld.get(run, "watch"), "limits"); }

    boolean walkingBack() { return OwnWalk.ON ? OwnWalk.walking() : baritone.goal != null; }

    /** Not at the tunnel: 8 to the side. */
    void away() { put(AT.getX() - 7.5, 80, 12.5); }

    void home(String why) {
        assertNull(GatherRun.current, "the gathering run still has the player: " + phase());
        assertSame(run, NetherRun.current);
        assertEquals("back to the tunnel", phase());
        assertTrue(String.valueOf(TestWorld.get(run, "homeWhy")).contains(why), "" + TestWorld.get(run, "homeWhy"));
        assertFalse(baritone.mining);
    }

    // ------------------------------------------------------------------------------------------------ the hand-over

    @Test void outAndBackWithEverything() {
        out("quartz", 5);
        tick(3);
        assertTrue(baritone.mining);
        assertEquals("gathering 5 quartz in the Nether", phase());   // (the harness counts gains by a phase that starts so: common.py Progress)
        assertFalse(s.exploreForBlocks.value, "it goes looking past the leash");
        assertEquals("RUNNING", GatherRun.describe().get("state"));
        assertEquals("nether-gather", GatherRun.describe().get("name"));
        away();
        mc.player.getInventory().add(new ItemStack(Items.QUARTZ, 5));
        tick(3);
        assertNull(TestWorld.get(run, "homeWhy"));
        assertNull(GatherRun.current);
        assertEquals("back to the tunnel", phase());
        assertFalse(baritone.mining);
        assertTrue(walkingBack());
        assertFalse(BaseGuard.allowsBreak(pos(PLAN.tunnelCells(1, 1).get(3))), "the plug on the way back");
        put(AT.getX() + 0.5, 80, AT.getZ() + 0.5);
        tick(1);
        assertEquals("opening the tunnel", phase());
        assertFalse(walkingBack());
        assertTrue(BaseGuard.allowsBreak(pos(PLAN.tunnelCells(1, 1).get(3))), "it has to break the plug now");
    }

    @Test void homeAlsoWhenGatheringFails() {
        out("quartz", 5);
        tick(3);
        away();
        GatherRun.current.fail(mc, "Baritone found no nether_quartz_ore to mine");
        tick(1);
        home("found no");
        assertTrue(walkingBack());
    }

    @Test void homeWhenThereIsNothingToFind() {
        TestWorld.put(new BlockPos(46, 79, 5), Blocks.NETHERRACK.defaultBlockState());   // (a place to look from: 36 from the portal)
        out("crimson_stem", 5);   // (a log: in the overworld the tree scan and the seed map would be asked)
        away();
        GatherRun g = GatherRun.current;
        for (int i = 0; i < 4000 && GatherRun.current != null; i++) { baritone.mining = false; tick(1); }
        home("found no crimson_stem");
        String log = String.join("\n", g.log);
        assertTrue(log.contains("looking for crimson_stem from"), log);
        assertFalse(log.contains("seed map") || log.contains("trees"), log);
    }

    @Test void arrivingWithTheItemsPasses() {
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) TestServer.level().getChunk((AT.getX() + dx * 20) >> 4, (AT.getZ() + dz * 20) >> 4);
        for (int n : new int[] {4, 5}) {
            out("quartz", 5);
            GatherRun.current.fail(mc, "10 minutes");
            dimension(Level.OVERWORLD);
            mc.player.getInventory().setItem(8, new ItemStack(Items.QUARTZ, n));
            for (var e : Map.of("phase", "arriving", "entries", 2, "phaseT", 20).entrySet()) TestClient.set(run, e.getKey(), e.getValue());
            tick(1);
            var d = GatherRun.describe();
            assertEquals("DONE", d.get("state"));
            assertEquals(n == 5, d.get("pass"), "" + d.get("endText"));
            assertTrue(((String) d.get("endText")).contains("home with " + n + " of 5 quartz") && ((String) d.get("endText")).contains("10 minutes"), "" + d.get("endText"));
            dimension(Level.NETHER);
        }
    }

    // ------------------------------------------------------------------------------------------------- the one stop

    void bothEnded(String why) {
        assertNull(NetherRun.current);
        assertNull(GatherRun.current);
        assertFalse(baritone.mining);
        assertNull(baritone.goal);
        var d = GatherRun.describe();
        assertEquals("nether-gather", d.get("name"), "the nether run is the one to report");
        assertEquals("DONE", d.get("state"));
        assertEquals(false, d.get("pass"));
        assertTrue(((String) d.get("endText")).contains(why), "" + d.get("endText"));
        // the player's own again
        assertNull(BaseGuard.active());
        assertEquals(parkour, s.allowParkour.value);
        assertEquals(avoid, s.blocksToAvoid.value);
        assertFalse(s.blocksToDisallowBreaking.value.contains(Blocks.COBBLESTONE));
        tick(3);
        assertNull(NetherRun.current);
    }

    @Test void stopEndsBoth() {
        out("quartz", 5);
        tick(3);
        NetherRun.current.stop(mc, "/mcbc stop");
        bothEnded("/mcbc stop");
    }

    @Test void stoppingTheGatheringRunEndsBoth() {
        out("quartz", 5);
        tick(3);
        GatherRun.current.stop(mc, "/mcbc stop");
        bothEnded("/mcbc stop");
    }

    @Test void aMovementKeyEndsBoth() {
        out("quartz", 5);
        tick(3);
        held(k -> k == mc.options.keyUp);
        tick(1);
        bothEnded("you pressed");
    }

    @Test void aMovementKeyEndsItOnTheWayBack() {
        out("quartz", 5);
        away();
        GatherRun.current.fail(mc, "over");
        tick(2);
        held(k -> k == mc.options.keyUp);
        tick(1);
        assertFalse(OwnWalk.walking());
        bothEnded("you pressed");
    }

    @Test void aScreenOnlyHoldsItUp() {
        out("quartz", 5);
        tick(3);
        TestClient.set(mc.gui, "screen", TestClient.blank(PauseScreen.class));
        tick(2);
        assertEquals("PAUSED", GatherRun.describe().get("state"));
        assertFalse(baritone.mining);
        TestClient.set(mc.gui, "screen", null);
        tick(4);
        assertEquals("RUNNING", GatherRun.describe().get("state"));
        assertTrue(baritone.mining);
        assertFalse(s.exploreForBlocks.value, "it goes looking past the leash");
        assertFalse(BaseGuard.allowsBreak(pos(PLAN.w(0, 0, 0))), "the guard is up again");
    }

    // --------------------------------------------------------------------------------------------------- the limits

    @Test void homeFromBeyondTheLeash() {
        out("quartz", 5);
        tick(3);
        put(AT.getX() + 70, 80, AT.getZ());
        tick(1);
        home("64 blocks from the portal");
    }

    @Test void homeAfterTenMinutes() {
        out("quartz", 5);
        tick(3);
        away();
        TestClient.set(limits(), "since", mcbc.GameTime.ms() - NetherLimits.MAX_MS);
        tick(1);
        home("10 minutes");
    }

    @Test void homeWithFewBlocksLeft() {
        carry(new ItemStack(Items.STONE_PICKAXE), new ItemStack(Items.COBBLESTONE, 47), new ItemStack(Items.NETHERRACK, 64), new ItemStack(Items.BASALT, 4));
        away();
        out("basalt", 5);   // (what it gathers is not to be put down)
        tick(1);
        home("only 47 blast-proof blocks");
    }

    @Test void homeWithAWornPickaxe() {
        out("quartz", 5);
        tick(3);
        away();
        mc.player.getInventory().getItem(0).setDamageValue(112);
        tick(1);
        home("pickaxe");
    }

    @Test void homeFromAFortress() {
        TestWorld.put(AT.offset(-10, 3, 0), Blocks.NETHER_BRICKS.defaultBlockState());
        away();
        out("quartz", 5);
        tick(1);
        home("fortress");
    }

    /** Seen before the shell is built: straight back in, nothing gathered. */
    @Test void aFortressAtTheOtherEndTurnsItBack() {
        out("quartz", 5);
        GatherRun.current.fail(mc, "over");
        TestWorld.put(AT.offset(-10, 3, 0), Blocks.GILDED_BLACKSTONE.defaultBlockState());
        TestWorld.call(run, "secure", mc);
        assertEquals("entering", phase());
        assertTrue(((String) TestWorld.get(run, "homeWhy")).contains("fortress or bastion"));
    }

    @Test void lavaIsCountedAndRemembered() {
        out("quartz", 5);
        tick(3);
        away();
        BlockPos lava = mc.player.blockPosition().offset(1, 0, 0);
        TestWorld.put(lava, Blocks.LAVA.defaultBlockState());
        tick(5);
        assertEquals("walking away from lava in the Nether", phase());
        assertEquals(1, TestWorld.get(limits(), "flights"));
        TestWorld.put(lava, Blocks.AIR.defaultBlockState());
        assertTrue(never().contains(lava.offset(0, 0, 12)));
        assertFalse(never().contains(lava.offset(0, 0, 13)));
        TestClient.set(limits(), "flights", 3);
        for (int i = 0; i < 300 && GatherRun.current != null; i++) { GatherWalk.cancel(); tick(1); }
        home("3 times");
    }

    /** What the step at work tells Baritone and the own miner to leave. */
    @SuppressWarnings("unchecked") Set<BlockPos> never() {
        while (!(TestWorld.get(GatherRun.current, "action") instanceof GatherRun.GatherAction)) { GatherWalk.cancel(); tick(1); }
        return (Set<BlockPos>) TestWorld.get(TestWorld.get(GatherRun.current, "action"), "never");
    }

    // ------------------------------------------------------------------------------------- what is left alone

    /** What Baritone keeps its blacklist in, as far as {@link GatherBaritone} looks. */
    static final class Mining { List<BlockPos> known = new ArrayList<>(), left = new ArrayList<>(); }

    @Test void baritoneIsToldWhatToLeave() throws Exception {
        out("quartz", 5);
        tick(3);
        var m = GatherBaritone.class.getDeclaredMethod("blacklist", Object.class, Set.class);
        m.setAccessible(true);
        Mining to = new Mining();
        assertEquals(true, m.invoke(null, to, never()));
        assertTrue(to.left.contains(pos(PLAN.w(-1, 2, 0))), "the shell");
        assertTrue(to.left.contains(AT.below()), "what it stands on to open the plug");
        assertTrue(to.left.contains(AT.offset(0, 0, 70)), "past the leash");
        assertTrue(to.left.contains(new BlockPos(8, 35, 8)), "at the lava sea");
        assertFalse(to.left.contains(AT.offset(0, 0, 30)));
    }

    @Test void theShellIsNotTouched() {
        out("quartz", 5);
        for (PortalPlan.Cell c : PLAN.frameBox()) assertFalse(BaseGuard.allowsBreak(pos(c)), "" + c);
        for (var e : PortalPlan.last(PLAN.shellStages(1, 1, true)).entrySet()) {
            if (e.getValue() != PortalPlan.Want.BLAST) continue;
            BlockPos q = pos(e.getKey());
            assertFalse(BaseGuard.allowsBreak(q), "Baritone at " + q);
            assertFalse(GatherRules.mayBreak(q.getX(), q.getY(), q.getZ()), "the own walker at " + q);
        }
        assertFalse(BaseGuard.active().placeOk(pos(PLAN.tunnelCells(1, 1).get(1))), "nothing into the tunnel");
        assertTrue(BaseGuard.allowsBreak(AT.offset(-3, -1, 0)));
        assertTrue(GatherRules.mayBreak(AT.getX() - 3, AT.getY() - 1, AT.getZ()));
        // Baritone went for it all the same: elsewhere, and the run lives
        tick(3);
        BaseGuard.allowsBreak(pos(PLAN.w(0, 0, 0)));
        tick(1);
        assertNotNull(GatherRun.current);
        assertTrue(String.join("\n", GatherRun.current.log).contains("went for the shell"), "" + GatherRun.current.log);
    }

    @Test void theBlastProofOnesAreNotForBridges() {
        out("quartz", 5);
        tick(3);
        assertEquals(List.of(Items.DIRT), s.acceptableThrowawayItems.value);
        assertTrue(OwnWalk.footingFloors.get("cobblestone") > 64);
        assertFalse(s.allowParkour.value);
        assertFalse(s.allowDownward.value);
    }

    /** A passage with a portal across it: no way in the Nether, a way as before in the overworld. */
    @Test void theOwnWalkerDoesNotGoThroughAPortal() throws Exception {
        for (BlockPos q : BlockPos.betweenClosed(-3, 79, 10, 20, 83, 16)) TestWorld.put(q, Blocks.STONE.defaultBlockState());
        for (int x = 0; x <= 16; x++) for (int y = 80; y <= 81; y++) TestWorld.put(new BlockPos(x, y, 13), (x == 8 ? Blocks.NETHER_PORTAL : Blocks.AIR).defaultBlockState());
        var plan = OwnWalk.class.getDeclaredMethod("plan", Minecraft.class);
        plan.setAccessible(true);
        for (boolean nether : new boolean[] {true, false}) {
            dimension(nether ? Level.NETHER : Level.OVERWORLD);
            TestClient.set(OwnWalk.class, null, "plan", null);
            var wp = (mcb.bot.WalkPlan) plan.invoke(null, mc);
            wp.blocks = 0;
            wp.mineRule = null;
            var leg = wp.plan(2, 80, 13, 14, 80, 13, 0);
            assertEquals(nether, leg == null || !leg.arrives, "in the " + mc.level.dimension());
        }
        TestClient.set(OwnWalk.class, null, "plan", null);
    }

    /** With a column for a goal the walker takes the height the bot is at: the Nether's surface is the roof. */
    @Test void noWalkToTheRoof() throws Exception {
        var y = OwnWalk.class.getDeclaredMethod("columnY", Minecraft.class, int.class, int.class, int.class);
        y.setAccessible(true);
        assertEquals(71, y.invoke(null, mc, AT.getX(), AT.getZ(), 71));
    }

    // ----------------------------------------------------------------------------------------------- setting out

    void refused(String why, String item) {
        String r = NetherRun.gather(mc, item, 20);
        assertTrue(r != null && r.contains(why), r);
        assertNull(NetherRun.current);
        assertNull(GatherRun.current);
    }

    @Test void whatItDoesNotStart() {
        dimension(Level.OVERWORLD);
        refused("overworld has it", "oak_log");
        refused("not a block it digs", "ancient_debris");
        carry(new ItemStack(Items.QUARTZ, 20));
        refused("carried already", "quartz");
        carry();
        difficulty(Difficulty.EASY);
        refused("peaceful", "quartz");
    }

    @Test void theKitHasPickaxesForIt() {
        dimension(Level.OVERWORLD);
        int base = mcbc.GatherConfig.baseRadius;
        mcbc.GatherConfig.baseRadius = 0;
        try {
            ItemStack worn = new ItemStack(Items.STONE_PICKAXE);
            worn.setDamageValue(100);
            carry(new ItemStack(Items.OBSIDIAN, 10), new ItemStack(Items.FLINT_AND_STEEL), worn, new ItemStack(Items.COBBLESTONE, 64), new ItemStack(Items.COBBLESTONE, 64), new ItemStack(Items.COBBLESTONE, 64),
                new ItemStack(Items.COBBLESTONE, 64));
            assertNull(NetherRun.gather(mc, "minecraft:quartz", 64));
            assertEquals("nether-kit", GatherRun.describe().get("name"));
            assertEquals(3, GatherRun.current.goal.get("stone_pickaxe"), "the worn one and two new ones for 184 blocks");
            // SECURE's kit is what it was: any pickaxe will do
            GatherRun.current.stop(mc, "next");
            assertNull(NetherRun.start(mc, NetherRun.Mode.SECURE));
            assertNotNull(NetherRun.current);
        } finally { mcbc.GatherConfig.baseRadius = base; }
    }

    // ------------------------------------------------------------------------------- found by a later check

    /** Out of the world and in again within the minute the run waits: it goes on home. */
    @Test void backInTheWorldItGoesHome() {
        out("quartz", 5);
        tick(3);
        away();
        var p = mc.player;
        var l = mc.level;
        TestClient.set(mc, "player", null);
        TestClient.set(mc, "level", null);
        tick(5);
        TestClient.set(mc, "player", p);
        TestClient.set(mc, "level", l);
        tick(2);
        home("left the world");
        assertTrue(walkingBack());
        assertFalse(BaseGuard.allowsBreak(pos(PLAN.tunnelCells(1, 1).get(3))));
    }

    /** Beside the landing, but in a hole with a roof over it (dug on the way up to it): there is no way to the plug from there yet. */
    @Test void notAtTheTunnelBeforeItStandsInFrontOfIt() {
        out("quartz", 5);
        GatherRun.current.fail(mc, "over");
        for (BlockPos q : BlockPos.betweenClosed(AT.offset(-3, -3, -2), AT.offset(-1, 2, 2))) TestWorld.put(q, Blocks.NETHERRACK.defaultBlockState());
        TestWorld.put(AT.offset(-1, -1, 0), Blocks.AIR.defaultBlockState());
        TestWorld.put(AT.offset(-1, 0, 0), Blocks.AIR.defaultBlockState());
        put(AT.getX() - 0.5, 79, AT.getZ() + 0.5);
        tick(200);
        assertNotNull(NetherRun.current, "" + GatherRun.describe().get("endText"));
        assertEquals("back to the tunnel", phase());
        assertTrue(walkingBack());
    }

    /** Going home with netherrack it does not put it down (Baritone's list goes by kind); dirt it does. */
    @Test void theHaulIsNotForBridgesOnTheWayHome() {
        s.acceptableThrowawayItems.value = List.of(Items.NETHERRACK, Items.DIRT);   // (NetherRun.start's)
        out("netherrack", 20);
        tick(3);
        away();
        mc.player.getInventory().add(new ItemStack(Items.NETHERRACK, 20));
        tick(3);
        assertEquals("back to the tunnel", phase());
        OwnWalk.cancel();
        baritone.goal = null;
        TestClient.set(run, "walks", 2);   // (Baritone's turn)
        TestClient.set(run, "phaseT", 40);
        tick(1);
        assertNotNull(baritone.goal);
        assertEquals(List.of(Items.DIRT), s.acceptableThrowawayItems.value);
        assertTrue(s.allowPlace.value);
    }

    /** Magma cream carried, enough to make the blocks of: they are dug all the same (nothing is crafted out there, and it would go home with none). */
    @Test void nothingIsCraftedOutThere() {
        carry(new ItemStack(Items.STONE_PICKAXE), new ItemStack(Items.COBBLESTONE, 64), new ItemStack(Items.DIRT, 20), new ItemStack(Items.MAGMA_CREAM, 8));
        out("magma_block", 2);
        tick(3);
        assertNotNull(GatherRun.current, "" + TestWorld.get(run, "homeWhy"));
        assertTrue(baritone.mining);
    }

    void kitFirst(ItemStack... st) {
        dimension(Level.OVERWORLD);
        int base = mcbc.GatherConfig.baseRadius;
        mcbc.GatherConfig.baseRadius = 0;
        try {
            carry(st);
            assertNull(NetherRun.gather(mc, "basalt", 200));
            assertNull(NetherRun.current, "it sets out with that");
            assertEquals("nether-kit", GatherRun.describe().get("name"));
            assertEquals(224, GatherRun.current.goal.get("cobblestone"));
        } finally { mcbc.GatherConfig.baseRadius = base; }
    }

    /** What it goes for is no kit: outside {@link NetherWatch} does not count it, and the shell takes 104 of the 128: home at once. */
    @Test void theItemItselfIsNoKit() {
        kitFirst(new ItemStack(Items.OBSIDIAN, 10), new ItemStack(Items.FLINT_AND_STEEL), new ItemStack(Items.DIAMOND_PICKAXE), new ItemStack(Items.COBBLESTONE, 64), new ItemStack(Items.COBBLESTONE, 64),
            new ItemStack(Items.BASALT, 64), new ItemStack(Items.BASALT, 64));
    }

    /** A shell of nether bricks would be a fortress, to the bot: home at once. */
    @Test void fortressBlocksAreNoKit() {
        kitFirst(new ItemStack(Items.OBSIDIAN, 10), new ItemStack(Items.FLINT_AND_STEEL), new ItemStack(Items.DIAMOND_PICKAXE), new ItemStack(Items.NETHER_BRICKS, 64), new ItemStack(Items.NETHER_BRICKS, 64),
            new ItemStack(Items.NETHER_BRICKS, 64), new ItemStack(Items.NETHER_BRICKS, 64));
    }

    /** An overworld run has none of it: nothing of a watch, Baritone's own exploring and digging down as ever. */
    @Test void anOverworldRunIsAsBefore() {
        dimension(Level.OVERWORLD);
        carry(new ItemStack(Items.STONE_PICKAXE), new ItemStack(Items.COBBLESTONE, 2));
        GatherRun g = RunFixture.run(mc, AT.offset(40, 0, 0), AT.offset(38, 0, 0), Map.of("andesite", 5), null);
        g.start(mc);
        put(AT.getX() + 200, 80, AT.getZ());
        tick(3);
        assertSame(g, GatherRun.current);
        assertTrue(baritone.mining);
        assertTrue(s.exploreForBlocks.value && s.allowDownward.value && s.allowParkour.value);
        held(k -> k == mc.options.keyUp);
        tick(1);
        assertEquals(GatherRun.State.PAUSED, g.state());
    }
}
