package mcbc.gather;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import mcb.gather.Planner;
import mcb.gather.Recipe;
import mcb.gather.Source;
import mcb.gather.Step;
import mcb.gather.TempBlocks;
import mcb.gather.recover.Failure;
import mcb.gather.recover.Recovery;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.Test;

/** The recovery rules in the run itself: switched off the run is as it was, switched on a failed step has a way on. */
class RecoverTest {
    private static final BlockPos HERE = new BlockPos(0, 64, 0);
    /** The game does not know the first (it fails with "unknown recipe"), and the planner likes it better. */
    private static final Recipe BAD = Recipe.craft("t:bad", true, "oak_planks", 8, List.of(List.of("oak_log")));
    private static final Recipe GOOD = Recipe.craft("t:good", true, "oak_planks", 4, List.of(List.of("oak_log")));

    private static GatherRun run(Client c, BlockPos home, Map<String, Integer> goal, String mode, Recipe... recipes) {
        return run(c, home, goal, mode, null, Map.of(), recipes);
    }

    private static GatherRun run(Client c, BlockPos home, Map<String, Integer> goal, String mode, Storage st, Map<String, Source> sources, Recipe... recipes) {
        GameFacts f = Client.facts(recipes);
        Client.set(GameFacts.class, "planner", f, new Planner(List.of(recipes), sources, Map.of()));
        f.list = List.of(recipes);
        f.fuel = Map.of();
        f.recipes.put("t:chest", Client.shapeless(net.minecraft.world.item.crafting.Ingredient.of(Items.OAK_PLANKS)));
        f.recipes.put("t:good", Client.shapeless(net.minecraft.world.item.crafting.Ingredient.of(Items.OAK_LOG)));
        GatherRun r = c.run(home, goal, st, f);
        Client.set(GatherRun.class, "recover", r, Recover.of(r, mode));
        Client.set(GatherRun.class, "recoverRead", r, true);
        return r;
    }

    private static long count(GatherRun r, String s) { return r.log.stream().filter(l -> l.contains(s)).count(); }

    @Test void withoutTheRulesThreeEqualFailuresEndTheRun() {
        for (String mode : List.of("off", "report")) {
            Client c = new Client();
            c.me.getInventory().add(new ItemStack(Items.OAK_LOG, 4));
            GatherRun r = run(c, HERE, Map.of("oak_planks", 4), mode, BAD, GOOD);
            assertEquals(mode.equals("off"), Client.get(GatherRun.class, "recover", r) == null);
            c.ticks(r, 5000);
            assertEquals(3, count(r, "failed: unknown recipe t:bad"), r.log.toString());
            assertEquals(1, count(r, "FAIL unknown recipe t:bad"), r.log.toString());
            assertEquals(0, count(r, "recovery:"), r.log.toString());
        }
    }

    @Test void aRecipeThatFailsIsReplacedByAnother() {
        Client c = new Client();
        c.me.getInventory().add(new ItemStack(Items.OAK_LOG, 4));
        GatherRun r = run(c, HERE.offset(30, 0, 0), Map.of("oak_planks", 4), "on", BAD, GOOD);   // (far from home: no build starts here)
        c.ticks(r, 500);
        assertEquals(1, count(r, "failed: unknown recipe t:bad"), r.log.toString());
        assertEquals(1, count(r, "recovery: OTHER_WAY"), r.log.toString());
        assertEquals(4, c.me.getInventory().countItem(Items.OAK_PLANKS), r.log.toString());
    }

    @Test void whatCannotBeGotIsNamedAtTheEnd() {
        Client c = new Client();
        c.me.getInventory().add(new ItemStack(Items.OAK_LOG, 4));
        GatherRun r = run(c, HERE, Map.of("oak_planks", 4), "on", BAD);
        c.ticks(r, 5000);
        assertEquals(GatherRun.State.DONE, r.state, r.log.toString());
        assertEquals(1, count(r, "FAIL unknown recipe t:bad"), r.log.toString());   // (the log keeps the words the harness looks for)
        assertTrue(c.me.said.get(c.me.said.size() - 1).contains("Still missing: 4 oak planks."), c.me.said.toString());
    }

    /** Nothing walks here: the walk home fails, is tried to another cell, then with digging and placing, and only then the run ends. */
    @Test void aFailedWalkHomeIsTriedTwiceMore() {
        for (String mode : List.of("off", "on")) {
            Client c = new Client();
            c.me.getInventory().add(new ItemStack(Items.OAK_PLANKS, 4));
            GatherRun r = run(c, HERE.offset(10, 0, 0), Map.of("oak_planks", 4), mode, GOOD);
            Set<BlockPos> aims = new LinkedHashSet<>();
            GatherBaritone.walk = aims::add;
            boolean places = false;
            for (int i = 0; i < 60_000 && GatherRun.current == r; i++) {
                GatherRun.tick(c.mc);
                Object a = Client.get(GatherRun.class, "action", r);
                places |= a != null && count(r, "recovery: OTHER_WAY") == 1 && GatherBaritone.mayPlace && (Integer) Client.get(a.getClass().getSuperclass(), "t", a) < 100;
            }
            assertEquals(1, count(r, "FAIL could not walk back"), r.log.toString());
            boolean on = mode.equals("on");
            assertEquals(on ? 1 : 0, count(r, "recovery: ELSEWHERE"), r.log.toString());
            assertEquals(on ? 1 : 0, count(r, "recovery: OTHER_WAY"), r.log.toString());
            assertEquals(on, aims.size() > 1, "another cell: " + aims);
            assertEquals(on, places, "digs and places from the start");
            if (on) assertTrue(c.me.said.get(c.me.said.size() - 1).contains("Walk to the site yourself"), c.me.said.toString());
        }
    }

    /** From far away another cell by the box would be the same walk again: at once the one that digs. */
    @Test void farFromHomeItDoesNotWalkTheSameWayTwice() {
        Client c = new Client();
        c.me.getInventory().add(new ItemStack(Items.OAK_PLANKS, 4));
        GatherRun r = run(c, HERE.offset(100, 0, 0), Map.of("oak_planks", 4), "on", GOOD);
        c.ticks(r, 60_000);
        assertEquals(0, count(r, "recovery: ELSEWHERE"), r.log.toString());
        assertEquals(1, count(r, "recovery: OTHER_WAY"), r.log.toString());
        assertEquals(2, count(r, "failed: could not walk back"), r.log.toString());
    }

    @Test void aTableItCannotReachSendsItSomewhereElse() {
        Client c = new Client();
        c.put(HERE.offset(12, 0, 0), Blocks.CRAFTING_TABLE.defaultBlockState());
        c.me.getInventory().add(new ItemStack(Items.OAK_PLANKS, 9));
        GatherRun r = run(c, HERE, Map.of("chest", 1), "on",
            Recipe.craft("t:chest", false, "chest", 1, List.of(List.of("oak_planks"), List.of("oak_planks"))), Recipe.craft("t:table", true, Planner.TABLE, 1, List.of(List.of("oak_planks"))));
        c.ticks(r, 60_000);
        assertTrue(count(r, "failed: could not walk to the crafting_table") >= 1, r.log.toString());
        assertEquals(1, count(r, "recovery: ELSEWHERE"), r.log.toString());
        assertTrue(GatherBaritone.calls.contains("run"), GatherBaritone.calls.toString());
        assertEquals(GatherRun.State.DONE, r.state, "it ends");
    }

    /** A pause is not time spent: a way on is not over because the player had the game for an hour. */
    @Test void onlyTicksAtWorkCount() {
        Client c = new Client();
        c.me.getInventory().add(new ItemStack(Items.OAK_PLANKS, 4));
        GatherRun r = run(c, HERE.offset(30, 0, 0), Map.of("oak_planks", 4), "on", GOOD);
        c.ticks(r, 100);
        Object rec = Client.get(GatherRun.class, "recover", r);
        long t = (Long) Client.get(Recover.class, "clock", rec);
        assertEquals(100 * 50, t);
        r.pause(c.mc, "test");
        c.ticks(r, 1000);
        assertEquals(t, Client.get(Recover.class, "clock", rec));
    }

    private static final Source DIRT = new Source("dirt", List.of("dirt", "grass_block"), List.of(), 1);
    private static final Recipe CHEST = Recipe.craft("t:chest", false, "chest", 1, List.of(List.of("oak_planks"), List.of("oak_planks")));
    private static final Recipe TABLE = Recipe.craft("t:table", true, Planner.TABLE, 1, List.of(List.of("oak_planks")));

    /** Ticks until the run ends, or until it starts the build (which needs more of the game than there is here). */
    private static boolean builds(Client c, GatherRun r, int max) {
        for (int i = 0; i < max && GatherRun.current == r && r.state == GatherRun.State.RUNNING; i++) {
            try { GatherRun.tick(c.mc); } catch (LinkageError e) { return List.of(e.getStackTrace()).toString().contains("startBuild"); }
        }
        return r.state == GatherRun.State.BUILDING || count(r, "the build did not start") > 0;
    }

    @Test void aGoalWithDirtIsPlannedAhead() {
        for (String mode : List.of("off", "report", "on")) {
            Client c = new Client();
            c.me.getInventory().add(new ItemStack(Items.OAK_LOG, 4));
            GatherRun r = run(c, HERE.offset(30, 0, 0), new LinkedHashMap<>(Map.of("oak_planks", 4, "dirt", 32)), mode, null, Map.of("dirt", DIRT), GOOD);
            boolean looked = false;
            for (int i = 0; i < 300; i++) { c.ticks(r, 1); looked |= !mode.equals("off") && (Double) Client.get(Recover.class, "left", Client.get(GatherRun.class, "recover", r)) > 0; }
            assertEquals(0, count(r, "internal error"), mode + r.log);
            assertEquals(!mode.equals("off"), looked, "it looked at the work left");
        }
    }

    @Test void withEnoughDirtItGoesOnAsWithoutTheRules() {
        for (String mode : List.of("off", "on")) {
            Client c = new Client();
            c.me.getInventory().add(new ItemStack(Items.OAK_LOG, 1));
            c.me.getInventory().add(new ItemStack(Items.DIRT, 28));
            Map<String, Integer> g = new LinkedHashMap<>();
            g.put("dirt", 32); g.put("oak_planks", 4);
            GatherRun r = run(c, HERE.offset(30, 0, 0), g, mode, null, Map.of("dirt", DIRT), GOOD);
            r.temp = new TempBlocks(List.of("dirt"), 32, r::note);
            GatherBaritone.walk = c.me::at;
            boolean b = builds(c, r, 100_000);
            assertEquals(1, count(r, "28 dirt instead of 32"), mode + r.log);
            assertTrue(b, mode + r.log);
        }
    }

    /** A supply chest it could not open holds what it gave up: the builder fetches from there. It goes home once and builds. */
    @Test void whatAClosedSupplyChestHoldsIsNoReasonToTurnBack() {
        Client c = new Client();
        c.me.getInventory().add(new ItemStack(Items.OAK_LOG, 1));
        c.me.getInventory().add(new ItemStack(Items.BIRCH_LOG, 1));
        Storage st = new Storage(HERE, 32);
        Storage.Box b = new Storage.Box(new BlockPos(2, 64, 0), null, "chest");
        b.read = b.supply = true; b.items.put(Items.BIRCH_PLANKS, 4); b.skipped = "it does not open";
        st.boxes.add(b);
        Map<String, Integer> g = new LinkedHashMap<>();
        g.put("birch_planks", 4); g.put("oak_planks", 4);
        GatherRun r = run(c, HERE, g, "on", st, Map.of(), Recipe.craft("t:birch", true, "birch_planks", 4, List.of(List.of("birch_log"))), GOOD);
        assertTrue(builds(c, r, 5000), "round " + r.rounds + r.log.subList(0, Math.min(20, r.log.size())));
        assertEquals(0, count(r, "recovery: STOP"), r.log.toString());
        assertEquals(4, c.me.getInventory().countItem(Items.OAK_PLANKS));
    }

    @Test void fromAnotherPlaceItDoesNotGoToTheSiteFirst() {
        Client c = new Client();
        c.put(HERE.offset(12, 0, 0), Blocks.CRAFTING_TABLE.defaultBlockState());
        c.me.getInventory().add(new ItemStack(Items.OAK_PLANKS, 9));
        GatherRun r = run(c, HERE, Map.of("chest", 1), "on", CHEST, TABLE);
        Client.set(GatherRun.class, "hauled", r, true);
        List<String> phases = new ArrayList<>();
        for (int i = 0; i < 20_000 && GatherRun.current == r; i++) {
            GatherRun.tick(c.mc);
            if (GatherBaritone.calls.remove("run")) c.me.at(HERE.offset(-45, 0, 0));
            if (phases.isEmpty() || !phases.get(phases.size() - 1).equals(r.phase)) phases.add(r.phase);
        }
        int away = phases.indexOf("trying another place");
        assertTrue(away > 0 && phases.size() > away + 1, phases.toString());
        assertTrue(phases.get(away + 1).startsWith("crafting"), phases.toString());
    }

    @Test void aPauseDoesNotEndTheWalkToAnotherPlace() {
        Client c = new Client();
        c.put(HERE.offset(12, 0, 0), Blocks.CRAFTING_TABLE.defaultBlockState());
        c.me.getInventory().add(new ItemStack(Items.OAK_PLANKS, 9));
        GatherRun r = run(c, HERE, Map.of("chest", 1), "on", CHEST, TABLE);
        for (int i = 0; i < 20_000 && !r.phase.equals("trying another place"); i++) GatherRun.tick(c.mc);
        r.pause(c.mc, "test");
        r.resume(c.mc);
        GatherBaritone.calls.clear();
        c.ticks(r, 50);
        assertEquals("trying another place", r.phase);
        assertTrue(GatherBaritone.calls.contains("run"));
    }

    /** What was set aside comes back at the end, from home. */
    @Test void itWalksHomeToStartAfresh() {
        Client c = new Client();
        c.me.getInventory().add(new ItemStack(Items.OAK_LOG, 1));
        c.me.getInventory().add(new ItemStack(Items.BIRCH_LOG, 1));
        Map<String, Integer> g = new LinkedHashMap<>();
        g.put("birch_planks", 4); g.put("oak_planks", 4);
        GatherRun r = run(c, HERE.offset(30, 0, 0), g, "on", Recipe.craft("t:birch", true, "birch_planks", 4, List.of(List.of("birch_log"))), GOOD);
        Set<BlockPos> aims = new LinkedHashSet<>();
        GatherBaritone.walk = q -> { aims.add(q); c.me.at(q); };
        c.ticks(r, 2000);
        assertEquals(1, count(r, "recovery: SET_ASIDE"), r.log.toString());
        assertEquals(1, count(r, "recovery: START_FRESH"), r.log.toString());
        assertEquals(Set.of(HERE.offset(30, 0, 0)), aims);
        assertEquals(GatherRun.State.DONE, r.state);
    }

    @Test void whatWasGivenUpForTheSitesChestIsNotGivenUpForTheBuild() {
        Client c = new Client();
        c.me.getInventory().add(new ItemStack(Items.OAK_PLANKS, 9));
        GatherRun r = run(c, HERE.offset(30, 0, 0), Map.of("chest", 1), "on", Recipe.craft("t:no", true, "chest", 1, List.of(List.of("oak_planks"))));
        Client.set(GatherRun.class, "depotGoal", r, new LinkedHashMap<>(Map.of("chest", 2)));
        for (int i = 0; i < 40 && count(r, "carrying loads instead") == 0; i++) GatherRun.tick(c.mc);
        assertEquals(1, count(r, "carrying loads instead"), r.log.toString());
        assertEquals(GatherRun.State.RUNNING, r.state);
        assertEquals(Set.of(), ((Recovery) Client.get(Recover.class, "rules", Client.get(GatherRun.class, "recover", r))).without());
    }

    @Test void storageIsPlannedWithoutWhatItDoesNotGive() {
        Client c = new Client();
        Storage st = new Storage(HERE, 32);
        Storage.Box b = new Storage.Box(new BlockPos(2, 64, 0), null, "chest");
        b.read = true; b.items.put(Items.OAK_PLANKS, 4); st.boxes.add(b);
        GatherRun r = run(c, HERE, Map.of("oak_planks", 4), "on", st, Map.of(), GOOD);
        assertEquals(Map.of("oak_planks", 4), r.plan(c.mc, r.facts.planner, Set.of()).take());
        assertEquals(Map.of(), r.plan(c.mc, r.facts.planner, Set.of("oak_planks")).take());
    }

    /** Ten minutes without getting anything end a way on; something got, or a long walk, does not (the walk: for ten more). */
    @Test void aWayOnHasItsTime() {
        for (String what : List.of("nothing", "gain", "walk")) {
            Client c = new Client();
            GatherRun r = run(c, HERE, Map.of("dirt", 32), "on", null, Map.of("dirt", DIRT), GOOD);
            Recover rec = (Recover) Client.get(GatherRun.class, "recover", r);
            r.temp = new TempBlocks(List.of("dirt"), 32, r::note);   // (else it goes for cobblestone, which nothing here gives: a plan without a step)
            Step dig = r.plan(c.mc).first();
            assertInstanceOf(Step.Gather.class, dig);
            rec.begin(c.mc, dig);
            assertEquals(Recovery.Rung.ELSEWHERE, rec.failed(c.mc, Failure.of("Baritone found no dirt to mine", dig), HERE).rung());
            rec.begin(c.mc, dig);
            int end = 0;
            for (int t = 1; t < 40_000 && end == 0; t++) {
                if (what.equals("gain") && t == 100) c.me.getInventory().add(new ItemStack(Items.DIRT, 1));
                if (what.equals("walk")) c.me.at(HERE.offset(t / 10, 0, 0));
                if (rec.tick(c.mc)) end = t;
            }
            assertEquals(switch (what) { case "gain" -> 0; case "walk" -> 2 * 12_000; default -> 12_000; }, end, 1300, what);
            if (end > 0) assertNotNull(rec.again(c.mc, c.me.blockPosition()).rung());
            assertSame(dig, rec.step());
        }
    }

    /** A run that went home without 4 birch planks (a closed supply chest has {@code inChest}) and arrives with {@code used} of the {@code kind} gone. */
    private static GatherRun arrives(Client c, int inChest, net.minecraft.world.item.Item kind, int used) {
        c.me.getInventory().add(new ItemStack(Items.OAK_LOG, 1));
        c.me.getInventory().add(new ItemStack(Items.BIRCH_LOG, 2));   // (enough for the planner to think it can make more)
        c.me.getInventory().add(new ItemStack(Items.BIRCH_PLANKS, 4));
        c.me.getInventory().add(new ItemStack(Items.SPRUCE_LOG, 2));
        c.me.getInventory().add(new ItemStack(Items.SPRUCE_PLANKS, 8));
        Storage st = new Storage(HERE, 32);
        Storage.Box b = new Storage.Box(new BlockPos(2, 64, 0), null, "chest");
        b.read = b.supply = true; b.items.put(Items.BIRCH_PLANKS, inChest); b.skipped = "it does not open";
        st.boxes.add(b);
        Map<String, Integer> g = new LinkedHashMap<>();
        g.put("birch_planks", 8); g.put("oak_planks", 4); g.put("spruce_planks", 8);
        GatherRun r = run(c, HERE, g, "on", st, Map.of(), Recipe.craft("t:birch", true, "birch_planks", 4, List.of(List.of("birch_log"))), GOOD,
            Recipe.craft("t:spruce", true, "spruce_planks", 4, List.of(List.of("spruce_log"))));
        ((mcb.gather.WalkSlack) Client.get(GatherRun.class, "walkSlack", r)).note("spruce_planks", 4);
        for (int i = 0; i < 3000 && !r.phase.equals("walking back to the build"); i++) GatherRun.tick(c.mc);
        assertEquals("walking back to the build", r.phase, r.log.toString());
        c.me.getInventory().clearOrCountMatchingItems(x -> x.is(kind), used, c.me.inventoryMenu.getCraftSlots());
        return r;
    }

    /** What the way home used of its own slack is no shortage, whatever a closed supply chest holds besides. */
    @Test void theSlackOfTheWayHomeStillCountsBesideAClosedChest() {
        Client c = new Client();
        GatherRun r = arrives(c, 4, Items.SPRUCE_PLANKS, 2);
        assertTrue(builds(c, r, 3000), r.log.toString());
        assertEquals(1, count(r, "extra for the way home: building"), r.log.toString());
        assertEquals(0, count(r, "short again"), r.log.toString());
    }

    /** The chest had just enough; the way home used one more: it does not build short, and it ends. */
    @Test void whatTheClosedChestNoLongerCoversIsMissing() {
        Client c = new Client();
        GatherRun r = arrives(c, 4, Items.BIRCH_PLANKS, 1);
        assertFalse(builds(c, r, 20_000), r.log.toString());
        assertEquals(1, count(r, "short again"), r.log.toString());
        assertEquals(GatherRun.State.DONE, r.state, r.log.toString());
    }

    @Test void aPauseDoesNotEndTheDiggingWalkHome() {
        Client c = new Client();
        c.me.getInventory().add(new ItemStack(Items.OAK_PLANKS, 4));
        GatherRun r = run(c, HERE.offset(50, 0, 0), Map.of("oak_planks", 4), "on", GOOD);
        for (int i = 0; i < 60_000 && count(r, "recovery: OTHER_WAY") == 0; i++) GatherRun.tick(c.mc);   // (over 64 blocks from home it may place anyway)
        c.ticks(r, 5);
        assertTrue(GatherBaritone.mayPlace);
        r.pause(c.mc, "test");
        r.resume(c.mc);
        GatherBaritone.mayPlace = false;
        c.ticks(r, 5);
        assertEquals("walking back to the build", r.phase);
        assertTrue(GatherBaritone.mayPlace, "it still digs and places from the start");
    }

    /** Of two things given up, the one a closed supply chest holds is not named as missing. */
    @Test void theStopDoesNotNameWhatAClosedChestHolds() {
        Client c = new Client();
        c.me.getInventory().add(new ItemStack(Items.OAK_LOG, 1));
        c.me.getInventory().add(new ItemStack(Items.BIRCH_LOG, 1));
        Storage st = new Storage(HERE, 32);
        Storage.Box b = new Storage.Box(new BlockPos(2, 64, 0), null, "chest");
        b.read = b.supply = true; b.items.put(Items.BIRCH_PLANKS, 4); b.skipped = "it does not open";
        st.boxes.add(b);
        Map<String, Integer> g = new LinkedHashMap<>();
        g.put("birch_planks", 4); g.put("oak_planks", 4);
        GatherRun r = run(c, HERE, g, "on", st, Map.of(), Recipe.craft("t:birch", true, "birch_planks", 4, List.of(List.of("birch_log"))), BAD);
        c.ticks(r, 5000);
        String said = c.me.said.get(c.me.said.size() - 1);
        assertTrue(said.contains("Still missing: 4 oak planks.") && !said.contains("4 birch planks"), said);
    }

    /** In the run itself: the step that has had its time is stopped, and the next way on is taken. */
    @Test void aStepThatHasHadItsTimeIsStopped() {
        Client c = new Client();
        c.put(HERE.offset(12, 0, 0), Blocks.CRAFTING_TABLE.defaultBlockState());
        c.me.getInventory().add(new ItemStack(Items.OAK_PLANKS, 9));
        GatherRun r = run(c, HERE, Map.of("chest", 1), "on", CHEST, TABLE);
        for (int i = 0; i < 20_000 && !r.phase.equals("trying another place"); i++) {
            GatherRun.tick(c.mc);
        }
        assertEquals("trying another place", r.phase, r.log.toString());
        c.me.at(HERE.offset(-45, 0, 0));
        c.put(HERE.offset(-33, 0, 0), Blocks.CRAFTING_TABLE.defaultBlockState());
        for (int i = 0; i < 100 && !r.phase.startsWith("crafting"); i++) GatherRun.tick(c.mc);
        assertTrue(r.phase.startsWith("crafting"), r.phase + r.log);
        long failed = count(r, "  failed:"), on = count(r, "recovery:");
        Object rec = Client.get(GatherRun.class, "recover", r);
        long now = (Long) Client.get(Recover.class, "clock", rec) + 11 * 60_000;
        Client.set(Recover.class, "clock", rec, now);
        Client.set(Recover.class, "over", rec, now);
        Client.set(Recover.class, "fromAt", rec, now - 61_000);
        Client.set(Recover.class, "from", rec, c.me.blockPosition());
        GatherRun.tick(c.mc);
        assertEquals(failed, count(r, "  failed:"), r.log.toString());
        assertEquals(on + 1, count(r, "recovery:"), r.log.toString());
    }

    @Test void theReportSaysWhenNothingComesIn() {
        Client c = new Client();
        GatherRun r = run(c, HERE, Map.of("dirt", 32), "report", null, Map.of("dirt", DIRT), GOOD);
        Recover rec = (Recover) Client.get(GatherRun.class, "recover", r);
        for (int t = 0; t < 20 * 60 * 6; t++) assertFalse(rec.tick(c.mc));
        assertEquals(1, count(r, "stuck? nothing that counts has come in for 5 minutes"), r.log.toString());
    }

    /** The build did not start for want of what a supply chest was to give: what was given up is tried again. */
    @Test void gatheringAgainAfterTheBuildStartsAfresh() throws Exception {
        Client c = new Client();
        c.me.getInventory().add(new ItemStack(Items.OAK_LOG, 1));
        c.me.getInventory().add(new ItemStack(Items.BIRCH_LOG, 1));
        Storage st = new Storage(HERE, 32);
        Storage.Box b = new Storage.Box(new BlockPos(2, 64, 0), null, "chest");
        b.read = b.supply = true; b.items.put(Items.BIRCH_PLANKS, 4); b.skipped = "it does not open";
        st.boxes.add(b);
        Map<String, Integer> g = new LinkedHashMap<>();
        g.put("birch_planks", 4); g.put("oak_planks", 4);
        GatherRun r = run(c, HERE, g, "on", st, Map.of(), Recipe.craft("t:birch", true, "birch_planks", 4, List.of(List.of("birch_log"))), GOOD);
        assertTrue(builds(c, r, 5000), r.log.toString());
        Recovery before = (Recovery) Client.get(Recover.class, "rules", Client.get(GatherRun.class, "recover", r));
        assertEquals(Set.of("t:birch"), before.without());
        b.skipped = null;
        Class<?> driver = Class.forName("mcbc.Driver");
        Object last = Client.get(driver, "last", null), job = Client.get(driver, "job", null);
        try {
            Object end = Client.U.allocateInstance(Class.forName("mcbc.Job"));
            Client.set(end.getClass(), "endText", end, "not started: short of 4 birch planks");
            Client.set(driver, "job", null, null);
            Client.set(driver, "last", null, end);
            r.state = GatherRun.State.BUILDING;
            GatherRun.current = r;
            GatherRun.tick(c.mc);
        } finally { Client.set(driver, "last", null, last); Client.set(driver, "job", null, job); }
        assertEquals(1, count(r, "the build could not start; the run gets itself what"), r.log.toString());
        assertEquals(GatherRun.State.RUNNING, r.state);
        assertEquals(Set.of(), ((Recovery) Client.get(Recover.class, "rules", Client.get(GatherRun.class, "recover", r))).without());
    }

    /** Everything for the build is carried, only a first weapon is wanted (mobs, survival on): the rules said "all there, go home", home said "short: sword", for ever. */
    @Test void aFirstWeaponThatCannotBeMadeDoesNotHoldTheRun() {
        Client c = new Client();
        c.level.difficulty = net.minecraft.world.Difficulty.NORMAL;
        Client.set(net.minecraft.world.entity.player.Player.class, "foodData", c.me, new net.minecraft.world.food.FoodData());
        c.me.getInventory().add(new ItemStack(Items.OAK_PLANKS, 4));
        c.me.getInventory().add(new ItemStack(Items.OAK_LOG, 4));
        GatherRun r = run(c, HERE, Map.of("oak_planks", 4), "on", GOOD, Recipe.craft("t:sword", true, GatherRun.FIRST_WEAPON, 1, List.of(List.of("oak_log"))));
        boolean was = mcbc.Config.survivalLaunch;
        mcbc.Config.survivalLaunch = true;
        try { assertTrue(builds(c, r, 3000), "round " + r.rounds + r.log.subList(0, Math.min(20, r.log.size()))); }
        finally { mcbc.Config.survivalLaunch = was; }
        assertEquals(3, count(r, "failed: unknown recipe t:sword"), r.log.toString());
        assertEquals(1, count(r, "no first weapon: "), r.log.toString());
        assertEquals(0, count(r, "short again"), r.log.toString());
    }

    /** No sheep: the hunt is given up once, for the rules' plans too, and the rest is still got. */
    @Test void aHuntGivenUpIsNotPlannedAgain() {
        Client c = new Client();
        c.level.dim = net.minecraft.world.level.Level.NETHER;
        c.me.getInventory().add(new ItemStack(Items.SHEARS, 1));
        c.me.getInventory().add(new ItemStack(Items.OAK_LOG, 1));
        Source wool = new Source("white_wool", List.of(), List.of("shears"), 4, "sheep");
        Map<String, Integer> g = new LinkedHashMap<>();
        g.put("white_wool", 1); g.put("oak_planks", 4);
        GatherRun r = run(c, HERE.offset(30, 0, 0), g, "on", null, Map.of("white_wool", wool, "oak_log", new Source("oak_log", List.of("oak_log"), List.of(), 1)), GOOD, Recipe.craft("t:shears", true, "shears", 1, List.of(List.of("oak_log"))));
        c.ticks(r, 5000);
        assertEquals(1, count(r, "no more hunting for white_wool"), r.log.subList(0, Math.min(20, r.log.size())).toString());
        assertEquals(4, c.me.getInventory().countItem(Items.OAK_PLANKS), r.log.toString());
        assertEquals(GatherRun.State.DONE, r.state);
        assertTrue(c.me.said.get(c.me.said.size() - 1).contains("1 white wool"), c.me.said.toString());
    }

    /** Whatever makes the rounds go round: they end, and the run says why. */
    @Test void roundsThatChangeNothingEnd() {
        Client c = new Client();
        c.me.getInventory().add(new ItemStack(Items.OAK_LOG, 64));
        GatherRun r = run(c, HERE.offset(30, 0, 0), Map.of("oak_planks", 4), "on", GOOD);
        for (int i = 0; i < 1000 && GatherRun.current == r; i++) { Client.set(GatherRun.class, "action", r, null); GatherRun.tick(c.mc); c.me.getInventory().clearOrCountMatchingItems(x -> x.is(Items.OAK_PLANKS), 64, c.me.inventoryMenu.getCraftSlots()); }
        assertEquals(GatherRun.State.DONE, r.state, "round " + r.rounds);
        assertEquals(1, count(r, "FAIL got no further in 40 rounds"), r.log.toString());
        assertTrue(c.me.said.get(c.me.said.size() - 1).contains("got no further"), c.me.said.toString());
    }
}
