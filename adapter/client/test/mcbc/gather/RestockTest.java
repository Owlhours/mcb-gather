package mcbc.gather;

import static org.junit.jupiter.api.Assertions.*;

import java.util.LinkedHashMap;
import java.util.Map;
import mcb.gather.Step;
import mcb.schem.Schem;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * A gathered build that pauses "out of X" has X fetched by the gathering run and goes on; never against the player's own
 * pause or stop, never more than a few times.
 */
class RestockTest {
    static final String OUT = "out of Glass: 1 more needed. Put them in a supply container (or your inventory), then /mcbc resume.";
    final Client c = new Client();
    final BlockPos home = new BlockPos(0, 64, 0), chestAt = new BlockPos(4, 64, 0);
    final Map<String, Integer> goal = new LinkedHashMap<>(Map.of("glass", 8, "oak_door", 1));
    GatherRun r;
    PausedBuild job;

    @AfterEach void end() {
        PausedBuild.clear();
        GatherRun.current = null;
        BaseGuard.standing(null);
        BaseGuard.clear();
    }

    /** The run has handed over to the builder, which is now paused; {@code glass} of it lie in a base chest. */
    private void building(String reason, int glass) {
        var box = c.chest(chestAt);
        Storage st = new Storage(new BlockPos(0, 64, 0), 32);
        Storage.Box b = new Storage.Box(chestAt, null, "chest");
        b.read = true;
        if (glass > 0) { box.setItem(0, new ItemStack(Items.GLASS, glass)); b.items.put(Items.GLASS, glass); }
        st.boxes.add(b);
        GatherBaritone.walk = p -> c.me.at(p.offset(-2, 0, 0));
        r = c.run(home, goal, st, Client.facts());
        r.state = GatherRun.State.BUILDING;
        job = new PausedBuild(c, reason).outOf(Items.GLASS, 1);
    }

    private void ticks(int n) {
        for (int i = 0; i < n && GatherRun.current == r && !job.resumeAsked(); i++) GatherRun.tick(c.mc);
    }

    @Test void whatRanOutIsFetchedAndTheBuildGoesOn() {
        building(OUT, 4);
        ticks(2000);
        assertTrue(job.resumeAsked(), "not resumed: " + r.log);
        assertEquals(1, GatherRun.count(c.me, Items.GLASS), r.log.toString());   // (the one it was short of, not the whole goal)
        assertEquals(goal, r.goal);
        assertEquals(GatherRun.State.BUILDING, r.state);
        assertEquals(1, r.restocks);
    }

    @Test void theOwnersOwnPauseIsLeftAlone() {
        for (String why : new String[] {"/mcbc pause", "pause key", "you pressed a movement key", "you turned the view", "you clicked", "screen open (PauseScreen)", "died"}) {
            building(why, 4);
            ticks(200);
            assertFalse(job.resumeAsked(), why);
            assertEquals(0, r.restocks, why);
            assertEquals(GatherRun.State.BUILDING, r.state, why);
            end();
        }
    }

    /** /mcbc pause on a build that is paused already is still the player's pause. */
    @Test void aPauseOnTopOfThePauseIsTheOwners() {
        building(OUT, 4);
        job.call("pause", "/mcbc pause");
        ticks(200);
        assertFalse(job.resumeAsked());
        assertEquals(0, r.restocks);
    }

    @Test void theOwnerAtTheControlsHoldsTheBuild() {
        building(OUT, 4);
        var screen = Client.make(net.minecraft.client.gui.screens.PauseScreen.class);
        Client.set(net.minecraft.client.gui.Gui.class, "screen", c.mc.gui, screen);
        ticks(5);
        Client.set(net.minecraft.client.gui.Gui.class, "screen", c.mc.gui, null);
        ticks(200);   // (and not after the screen is gone either)
        assertFalse(job.resumeAsked());
        assertEquals(0, r.restocks);
        assertTrue(job.reason().startsWith("a screen was opened"), job.reason());
    }

    @Test void aStopWhileFetchingEndsItAndNothingResumes() {
        building(OUT, 4);
        GatherRun.tick(c.mc);
        assertEquals(1, r.restocks, r.log.toString());
        r.stop(c.mc, "/mcbc stop");
        assertNull(GatherRun.current);
        assertEquals(goal, r.goal);
        assertEquals("PAUSED", job.state());   // (/mcbc stop ends the build itself, with its own reason)
        assertFalse(job.resumeAsked());
    }

    /** A material that can't be had: build the rest, name the gap. */
    @Test void whatCannotBeGotIsLeftOutAndTheBuildGoesOn() {
        building(OUT, 0);
        ticks(2000);
        assertTrue(job.resumeAsked(), "not resumed: " + r.log);
        assertEquals("PAUSED", job.state());   // (it goes on at the next tick of the build)
        assertEquals(java.util.Set.of(mcb.mc.BlockFacts.itemId(Items.GLASS)), job.get("doWithout"));
        assertEquals(goal, r.goal);
        assertEquals(GatherRun.State.BUILDING, r.state);
    }

    /** The half-built box is refused with no base known at all (/mcbc base 0): the step goes further out, it does not end in an error. */
    @Test void aRefusalWithoutABaseIsNoError() {
        building(OUT, 0);
        Client.set(GatherRun.class, "storage", r, null);
        Step.Gather g = new Step.Gather("dirt", 1, mcb.gather.Sources.sources(Map.of()).get("dirt"), java.util.List.of("dirt"));
        var a = r.new GatherAction(g);
        a.sub = "leave";
        a.spot = a.leaveSpot(c.mc);
        assertTrue(Math.abs(a.spot[0]) + Math.abs(a.spot[1]) >= 16, java.util.Arrays.toString(a.spot));
        assertNull(a.tick(c.mc));
    }

    /** The site's chest is empty by now (the builder took it all): the old count does not cover what is short. */
    @Test void whatTheBuilderTookIsNotThereAnyMore() {
        building(OUT, 4);
        BlockPos site = new BlockPos(6, 64, 3);
        c.chest(site);
        mcbc.Driver.supplies.add(site);
        Storage.Box d = new Storage.Box(site, null, "chest");
        d.read = d.supply = d.depot = true;
        d.items.put(Items.GLASS, 64);
        d.atMs = System.currentTimeMillis() - 60_000;
        ((Storage) Client.get(GatherRun.class, "storage", r)).boxes.add(d);
        @SuppressWarnings("unchecked") var seen = (Map<BlockPos, mcbc.SupplyStock.Seen>) Client.get(mcbc.SupplyStock.class, "SEEN", null);
        seen.put(site, new mcbc.SupplyStock.Seen(Map.of(), Map.of(), System.currentTimeMillis(), true));   // (as the client saw it when the builder last had it open)
        ticks(2000);
        assertTrue(job.resumeAsked(), "not resumed: " + r.log);
        assertEquals(1, GatherRun.count(c.me, Items.GLASS), r.log.toString());
    }

    @Test void theOwnerResumingWhileItFetchesTakesTheBuildBack() {
        building(OUT, 4);
        GatherRun.tick(c.mc);
        assertEquals(GatherRun.State.RUNNING, r.state);
        job.state("RUNNING");   // /mcbc resume
        GatherRun.tick(c.mc);
        assertEquals(GatherRun.State.BUILDING, r.state, r.log.toString());
        assertEquals(goal, r.goal);
        assertEquals(1, r.restocks);
    }

    /** A death while fetching: the run ends by its rule, the build stays paused for its own (never resumed, never thrown away). */
    @Test void aDeathWhileFetchingLeavesTheBuildPaused() {
        building(OUT, 4);
        GatherRun.tick(c.mc);
        c.me.dead = true;
        ticks(50);
        assertNull(GatherRun.current);
        assertEquals("PAUSED", job.state());
        assertFalse(job.resumeAsked());
    }

    @Test void itFetchesThreeTimesAtMost() {
        building(OUT, 4);
        r.restocks = GatherRun.MAX_RESTOCKS;
        ticks(200);
        assertFalse(job.resumeAsked());
        assertEquals(GatherRun.State.BUILDING, r.state);
    }

    /** The fetch is a goal of its own; what is carried and the build still needs stays in it, so that nothing is crafted
     *  from it or put down on the way. Not the first goal's counts: those include what stands already. */
    @Test void whatTheBuildStillNeedsIsKeptWhileFetching() {
        building(OUT, 4);
        var inv = c.me.getInventory();
        inv.setItem(0, new ItemStack(Items.COBBLESTONE, 20));
        inv.setItem(1, new ItemStack(Items.OAK_PLANKS, 10));
        inv.setItem(2, new ItemStack(Items.DIRT, 64));
        inv.setItem(3, new ItemStack(Items.STICK, 5));   // (carried, and no longer needed)
        job.stillNeeds(Map.of(Items.GLASS, 1, Items.COBBLESTONE, 15, Items.OAK_PLANKS, 30, Items.OAK_DOOR, 1), 16);
        GatherRun.tick(c.mc);
        assertEquals(Map.of("glass", 1, "cobblestone", 15, "oak_planks", 10, "dirt", 16), r.goal, r.log.toString());
        ticks(2000);
        assertTrue(job.resumeAsked(), "not resumed: " + r.log);
        assertEquals(goal, r.goal);
    }

    /** What can't be had is left out, and only that: the materials kept for the build are in the fetch's goal too, and are still built with. */
    @Test void onlyWhatCannotBeGotIsLeftOutNotWhatIsKept() {
        building(OUT, 0);
        c.me.getInventory().setItem(0, new ItemStack(Items.COBBLESTONE, 20));
        job.stillNeeds(Map.of(Items.GLASS, 1, Items.COBBLESTONE, 15), 0);
        ticks(2000);
        assertTrue(job.resumeAsked(), "not resumed: " + r.log);
        assertEquals(java.util.Set.of(mcb.mc.BlockFacts.itemId(Items.GLASS)), job.get("doWithout"));
    }

    @Test void itFetchesAgainWhileTheBuildGetsOn() {
        building(OUT, 4);
        job.stillNeeds(Map.of(Items.GLASS, 1, Items.COBBLESTONE, 15), 0);
        r.restocks = GatherRun.MAX_RESTOCKS;
        r.needAtFetch = 40;   // (less to do than at the last fetch: that one was not for nothing)
        GatherRun.tick(c.mc);
        assertEquals(GatherRun.State.RUNNING, r.state, r.log.toString());
        assertEquals(16, r.needAtFetch);
    }

    @Test void itStopsFetchingWhenTheBuildDoesNotGetOn() {
        building(OUT, 4);
        job.stillNeeds(Map.of(Items.GLASS, 1, Items.COBBLESTONE, 15), 0);
        r.restocks = GatherRun.MAX_RESTOCKS;
        r.needAtFetch = 16;
        ticks(200);
        assertFalse(job.resumeAsked());
        r.restocks = GatherRun.MAX_RESTOCKS_ON;
        r.needAtFetch = 400;
        ticks(200);
        assertFalse(job.resumeAsked(), "not without end, even while it gets on");
    }

    /** Walled in by its own build: no dirt into the box to climb or bridge out, and no way broken through it. */
    @Test void nothingIsPutIntoTheBoxWhileFetching() {
        building(OUT, 4);
        c.me.getInventory().setItem(0, new ItemStack(Items.DIRT, 64));
        BlockPos in = r.origin, out = r.origin.offset(2, 0, 0);   // (beside the box: where the run may place)
        GatherRun.tick(c.mc);
        assertEquals(GatherRun.State.RUNNING, r.state);
        assertFalse(BaseGuard.allowsUse(c.me, net.minecraft.world.InteractionHand.MAIN_HAND, onTopOf(in.below())));
        assertFalse(BaseGuard.mayPlace(in));
        c.level.blocks.put(in, Blocks.DIRT.defaultBlockState());   // (not a kind of the schematic: its own scaffolding)
        assertFalse(BaseGuard.allowsBreak(in));
        assertTrue(BaseGuard.allowsUse(c.me, net.minecraft.world.InteractionHand.MAIN_HAND, onTopOf(out.below())));
        assertTrue(BaseGuard.mayPlace(out));
        BaseGuard.clear();   // (no base guard up: the box is kept all the same)
        assertFalse(BaseGuard.allowsBreak(in));
        assertFalse(BaseGuard.mayPlace(in));
        assertFalse(BaseGuard.allowsUse(c.me, net.minecraft.world.InteractionHand.MAIN_HAND, onTopOf(in.below())));
        r.stop(c.mc, "/mcbc stop");
        assertTrue(BaseGuard.mayPlace(in));
    }

    static net.minecraft.world.phys.BlockHitResult onTopOf(BlockPos p) {
        return new net.minecraft.world.phys.BlockHitResult(net.minecraft.world.phys.Vec3.atCenterOf(p), net.minecraft.core.Direction.UP, p, false);
    }

    @Test void theMouseWhileFetchingPausesTheRun() {
        building(OUT, 4);
        GatherRun.tick(c.mc);
        GatherRun.ownerMouse();
        GatherRun.tick(c.mc);
        assertEquals(GatherRun.State.PAUSED, r.state, r.log.toString());
        ticks(200);
        assertFalse(job.resumeAsked());
    }

    /** While it fetches, what stands of the build is not mined or walked through; the player's pause gives the hands back. */
    @Test void theBuildIsKeptWhileFetching() {
        building(OUT, 4);
        Client.set(GatherRun.class, "schem", r, new Schem(1, 1, 1, new char[] {(char) Block.getId(Blocks.GLASS.defaultBlockState())}));
        BlockPos built = r.origin;
        c.level.blocks.put(built, Blocks.GLASS.defaultBlockState());
        assertTrue(BaseGuard.allowsBreak(built));
        GatherRun.tick(c.mc);
        assertFalse(BaseGuard.allowsBreak(built));
        assertTrue(BaseGuard.wouldRefuse(built));
        r.pause(c.mc, "you pressed forward");
        assertTrue(BaseGuard.allowsBreak(built));
        r.resume(c.mc);
        assertFalse(BaseGuard.allowsBreak(built));
        r.stop(c.mc, "/mcbc stop");
        assertTrue(BaseGuard.allowsBreak(built));
    }
}
