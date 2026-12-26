package mcbc.gather;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import mcb.gather.Plan;
import mcb.gather.Source;
import mcb.gather.Step;
import mcb.gather.bulk.Ledger;
import net.minecraft.core.BlockPos;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** A build whose material is more than one inventory load: gathered a load at a time into caches, then carried to the site. */
class BulkTest {
    @TempDir Path dir;
    final Client c = new Client();
    /** The dig is at 0 64 0, the build site 100 blocks off. */
    final BlockPos home = new BlockPos(100, 64, 0), cacheAt = new BlockPos(2, 64, 0);

    /** What a game started without -Dmcbc.bulk runs with (read before any test sets it). */
    static final String DEFAULT = Bulk.mode;

    @BeforeEach void ledger() {
        Bulk.mode = "auto";
        c.mc.options.keyAttack.setDown(false);   // (the keys are the game's, not one test's)
        Bulk.ledgerPath = dir.resolve("ledger.tsv").toString();
        GatherBaritone.walk = p -> c.me.at(c.level.getBlockState(p).is(net.minecraft.world.level.block.Blocks.CHEST) ? p.offset(-2, 0, 0) : p);
    }

    // ---- carried shulker boxes

    ItemStack shulker(net.minecraft.world.item.Item item, int stacks) {
        ItemStack box = new ItemStack(Items.SHULKER_BOX);
        List<ItemStack> in = new java.util.ArrayList<>();
        for (int i = 0; i < stacks; i++) in.add(new ItemStack(item, 64));
        box.set(net.minecraft.core.component.DataComponents.CONTAINER, net.minecraft.world.item.component.ItemContainerContents.fromItems(in));
        return box;
    }

    String job(Object action) {
        for (int i = 0; i < 2000; i++) { String s = c.play(action, 1); if (s != null) return s; c.breakBox(); }
        return null;
    }

    static int boxed(GatherRun r, Client c) { return ShulkerCache.boxed(r, c.me).getOrDefault("cobblestone", 0); }

    @Test void aLoadGoesIntoACarriedShulkerBox() {
        Bulk.fullFree = 30;
        GatherRun r = run(40, null);
        carry(0, Items.CHEST, 1);
        carry(1, Items.SHULKER_BOX, 1);
        for (int i = 2; i < 12; i++) carry(i, Items.COBBLESTONE, 64);
        GatherRun.Action a = r.bulk.before(c.mc, r.plan(c.mc));
        assertInstanceOf(ShulkerCache.Job.class, a, r.log.toString());
        assertEquals("ok", job(a), r.log.toString());
        assertEquals(10 * 64 - 32, boxed(r, c), r.log.toString());
        assertEquals(32, GatherRun.count(c.me, Items.COBBLESTONE));
        assertEquals(10 * 64 - 32, r.bulk.cached().get("cobblestone"));
        assertTrue(r.storage.boxes.isEmpty(), "the box is in the inventory again, not storage");
        assertEquals(List.of(), new Ledger(Path.of(Bulk.ledgerPath)).read());
    }

    @Test void anotherBoxOfThePlayersIsNotTouched() {
        GatherRun r = run(40, null);
        carry(1, Items.SHULKER_BOX, 1);
        c.me.getInventory().setItem(1, shulker(Items.DIAMOND, 1));
        assertNull(ShulkerCache.toFill(r, c.me, Map.of(Items.COBBLESTONE, 640)));
        assertEquals(0, ShulkerCache.stacks(r, c.me));
    }

    @Test void theBoxesAreNotGatheredAgainAndAreEmptiedIntoTheSitesChest() {
        c.me.getInventory().setItem(1, shulker(Items.COBBLESTONE, 10));
        carry(2, Items.CHEST, 1);
        // 30 of the 40 stacks are in the chests at the site already
        Storage st = new Storage(new BlockPos(0, 64, 0), 0);
        List<SimpleContainer> site = new java.util.ArrayList<>();
        for (int[] at : new int[][] {{3, 27}, {5, 3}}) {
            BlockPos p = home.offset(at[0], 0, 0);
            SimpleContainer chest = c.chest(p);
            for (int i = 0; i < at[1]; i++) chest.setItem(i, new ItemStack(Items.COBBLESTONE, 64));
            site.add(chest);
            Storage.Box d = new Storage.Box(p, null, "chest");
            d.read = true; d.depot = true; d.supply = true;
            d.items.put(Items.COBBLESTONE, at[1] * 64);
            st.boxes.add(d);
        }
        GatherRun r = run(40, st);
        assertNotNull(r.bulk, "boxes filled by a run before make it a bulk run");
        Plan plan = r.plan(c.mc);
        assertTrue(plan.done(), "what the box holds is not gathered again: " + plan.steps());
        assertSame(Bulk.REPLAN, r.bulk.before(c.mc, plan));
        assertTrue(r.bulk.carrying);
        GatherRun.Action a = r.bulk.before(c.mc, r.plan(c.mc));
        assertInstanceOf(ShulkerCache.Job.class, a, r.log.toString());
        assertEquals("ok", job(a), r.log.toString());
        assertEquals(40 * 64, site.get(0).countItem(Items.COBBLESTONE) + site.get(1).countItem(Items.COBBLESTONE), r.log.toString());
        assertEquals(0, boxed(r, c));
        assertEquals(1, ShulkerCache.boxesCarried(c.me), "the player keeps the box");
    }

    @Test void aSmallBuildsRunIgnoresCarriedBoxes() {
        c.me.getInventory().setItem(1, shulker(Items.COBBLESTONE, 10));
        assertNull(run(20, null).bulk);
    }

    @Test void aBoxLeftStandingIsTakenBack() {
        BlockPos at = new BlockPos(2, 64, 0);
        c.level.blocks.put(at, net.minecraft.world.level.block.Blocks.SHULKER_BOX.defaultBlockState());
        SimpleContainer in = new SimpleContainer(27);
        in.setItem(0, new ItemStack(Items.COBBLESTONE, 64));
        c.hands.boxes.put(at, in);
        new Ledger(Path.of(Bulk.ledgerPath)).put(new Ledger.Cache(Ledger.id("", 2, 64, 0), "me", "test@101,64,1", "box", "", 2, 64, 0, Map.of("cobblestone", 64), 1));
        carry(0, Items.CHEST, 1);
        GatherRun r = run(40, null);
        GatherRun.Action a = r.bulk.before(c.mc, r.plan(c.mc));
        assertInstanceOf(ShulkerCache.Job.class, a, r.log.toString());
        assertEquals("ok", job(a), r.log.toString());
        assertEquals(64, boxed(r, c), r.log.toString());
        assertNull(r.bulk.out);
    }

    @AfterEach void restore() { Bulk.mode = DEFAULT; Bulk.ledgerPath = ""; Bulk.batchSlots = 16; Bulk.fullFree = 4; }

    /** A run for {@code stacks} stacks of cobblestone, which is got by breaking stone, with bulk gathering as start() sets it up. */
    GatherRun run(int stacks, Storage st) {
        GameFacts facts = Client.facts();
        try {
            var k = GameFacts.class.getDeclaredConstructors()[0];
            k.setAccessible(true);
            facts = (GameFacts) k.newInstance(new mcb.gather.Planner(List.of(), Map.of("cobblestone", new Source("cobblestone", List.of("stone"), List.of(), 1)), Map.of()));
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
        GatherRun r = c.run(home, Map.of("cobblestone", stacks * 64), st, facts);
        r.bulk = Bulk.maybe(c.mc, r);
        return r;
    }

    Storage.Box cache(Storage st, BlockPos at, int stacks) {
        SimpleContainer box = c.chest(at);
        for (int i = 0; i < stacks; i++) box.setItem(i, new ItemStack(Items.COBBLESTONE, 64));
        Storage.Box b = new Storage.Box(at, null, "chest");
        b.read = true;
        b.cache = true;
        if (stacks > 0) b.items.put(Items.COBBLESTONE, stacks * 64);
        st.boxes.add(b);
        return b;
    }

    void carry(int slot, net.minecraft.world.item.Item item, int n) { c.me.getInventory().setItem(slot, new ItemStack(item, n)); }

    @Test void bulkGatheringIsOffUnlessAskedFor() {
        Bulk.mode = DEFAULT;
        // everything that turns it on when asked for: material over a load, filled boxes carried, a cache in the ledger
        c.me.getInventory().setItem(1, shulker(Items.COBBLESTONE, 10));
        new Ledger(Path.of(Bulk.ledgerPath)).put(row(cacheAt, "me", 64));
        c.chest(cacheAt).setItem(0, new ItemStack(Items.COBBLESTONE, 64));
        GatherRun r = run(40, null);
        assertNull(r.bulk, r.log.toString());
        assertNull(r.storage);
        assertEquals("off", DEFAULT);
    }

    @Test void onlyMaterialOverOneLoadIsBulk() {
        assertNull(run(24, null).bulk);
        assertNull(GatherRun.current.storage);
        assertFalse(java.nio.file.Files.exists(dir.resolve("ledger.tsv.lock")), "a small build leaves no trace");
        GatherRun r = run(25, null);
        assertNotNull(r.bulk);
        assertNotNull(r.storage);
    }

    @Test void theBaseStockOfABigBuildIsLeftToTheHauling() {
        Storage st = new Storage(new BlockPos(0, 64, 0), 32);
        Storage.Box a = new Storage.Box(cacheAt, null, "chest");
        a.read = true; a.items.put(Items.COBBLESTONE, 20 * 64);
        st.boxes.add(a);
        assertNull(run(40, st).bulk);
    }

    @Test void thePlanGoesForALoadAndCountsWhatIsCached() {
        Storage st = new Storage(new BlockPos(0, 64, 0), 0);
        cache(st, cacheAt, 20);
        GatherRun r = run(50, st);
        carry(0, Items.CHEST, 1);
        Plan plan = r.plan(c.mc);
        assertTrue(plan.take().isEmpty(), "nothing comes back out of a cache while gathering: " + plan.steps());
        assertEquals(16 * 64, ((Step.Gather) plan.first()).count(), plan.steps().toString());
    }

    @Test void aGatherStepStopsAtAFullInventory() {
        GatherRun r = run(40, null);
        carry(0, Items.CHEST, 1);
        Plan plan = r.plan(c.mc);
        assertNull(r.bulk.before(c.mc, plan));
        Object gather = Client.action(r, "GatherAction", plan.first());
        assertNull(c.play(gather, 5));
        for (int i = 1; i < 33; i++) carry(i, Items.COBBLESTONE, 20);
        assertEquals("ok", c.play(gather, 2), r.log.toString());
        assertTrue(r.log.stream().anyMatch(l -> l.contains("inventory full")), r.log.toString());
    }

    @Test void theTemporaryBlocksGetItHomeFromTheDig() {
        GatherRun r = run(40, null);
        r.goal.put("dirt", 32);
        carry(0, Items.DIRT, 40);
        carry(1, Items.CHEST, 1);
        Plan plan = r.plan(c.mc);
        r.scaffoldRule(c.mc, plan);
        assertTrue(r.log.stream().noneMatch(l -> l.contains("allowed: dirt")), "kept for the build while gathering: " + r.log);
        r.depotGoal = Map.of("chest", 1);
        r.scaffoldRule(c.mc, r.plan(c.mc));
        for (int i = 0; i < 10; i++) r.scaffoldTick(c.mc);
        assertTrue(r.log.stream().anyMatch(l -> l.contains("scaffolding allowed: dirt")), r.log.toString());
    }

    /** The whole of it in ticks: what "mining" gives is put into the inventory; caches, then the site's chests, fill up. */
    @Test void aBigBuildIsGatheredThroughCachesAndCarriedToTheSite() {
        GatherRun r = run(40, null);
        int mined = 0;
        List<String> phases = new java.util.ArrayList<>();
        for (int i = 0; i < 6000 && GatherRun.current == r && !r.phase.startsWith("walking back"); i++) {
            if (GatherRun.count(c.me, Items.CHEST) == 0) c.me.getInventory().add(new ItemStack(Items.CHEST, 1));   // (as if crafted)
            GatherRun.tick(c.mc);
            if (r.phase.startsWith("gathering")) { c.me.getInventory().add(new ItemStack(Items.COBBLESTONE, 16)); mined += 16; }
            if (phases.isEmpty() || !phases.get(phases.size() - 1).equals(r.phase)) phases.add(r.phase);
        }
        String log = String.join("\n", r.log);
        assertTrue(r.phase.startsWith("walking back"), phases + "\n" + log);
        assertTrue(r.bulk.cachesPlaced >= 1 && r.bulk.carrying, log);
        int atSite = 0, carried = GatherRun.count(c.me, Items.COBBLESTONE);
        for (Storage.Box b : r.storage.boxes) if (b.depot) atSite += c.hands.boxes.get(b.pos).countItem(Items.COBBLESTONE);
        assertTrue(atSite + carried >= 40 * 64, atSite + " at the site, " + carried + " carried\n" + log);
        assertTrue(mined < 40 * 64 + 4 * 64, "not gathered twice: " + mined);
        assertTrue(new Ledger(Path.of(Bulk.ledgerPath)).read().stream().anyMatch(e -> e.role().equals("depot") && e.total() > 0), log);
    }

    Ledger.Cache row(BlockPos p, String owner, int n) {
        return new Ledger.Cache(Ledger.id("", p.getX(), p.getY(), p.getZ()), owner, "test@101,64,1", "cache", "", p.getX(), p.getY(), p.getZ(), Map.of("cobblestone", n), 1);
    }

    @Test void aPartnersRowsAreWrittenOnlyWhenThisRunChangesThemAndStayThePartners() {
        BlockPos at = new BlockPos(4, 64, 4), at2 = new BlockPos(6, 64, 4);
        c.chest(at).setItem(0, new ItemStack(Items.COBBLESTONE, 64));
        c.chest(at2).setItem(0, new ItemStack(Items.COBBLESTONE, 64));
        Ledger ledger = new Ledger(Path.of(Bulk.ledgerPath));
        ledger.put(row(at, "partner", 64), row(at2, "partner", 64));
        GatherRun r = run(40, null);
        ledger.put(row(at, "partner", 640));   // (the partner puts more into one of its caches)
        r.bulk.sync();
        Map<Integer, Ledger.Cache> now = ledger.read().stream().collect(java.util.stream.Collectors.toMap(Ledger.Cache::x, x -> x));
        assertEquals(640, now.get(4).total(), "not overwritten by the copy this run loaded");
        assertEquals("partner", now.get(4).owner());
        assertEquals("partner", now.get(6).owner());
        r.storage.box(at2).items.put(Items.COBBLESTONE, 32);   // (this run takes from the other one)
        r.bulk.sync();
        now = ledger.read().stream().collect(java.util.stream.Collectors.toMap(Ledger.Cache::x, x -> x));
        assertEquals(32, now.get(6).total());
        assertEquals("partner", now.get(6).owner(), "a changed row keeps its owner");
        assertEquals(640, now.get(4).total());
    }

    // ---- whose a container is (the player's: a player's containers stay untouched)

    static final String BUILD = "test@101,64,1";

    void record(String role, BlockPos p, Map<String, Integer> items) {
        new Ledger(Path.of(Bulk.ledgerPath)).put(new Ledger.Cache(Ledger.id("", p.getX(), p.getY(), p.getZ()), "me", BUILD, role, "", p.getX(), p.getY(), p.getZ(), items, 1));
    }

    static List<Ledger.Cache> rows() { return new Ledger(Path.of(Bulk.ledgerPath)).read(); }

    SimpleContainer standingBox(BlockPos p, ItemStack... in) {
        c.level.blocks.put(p, net.minecraft.world.level.block.Blocks.SHULKER_BOX.defaultBlockState());
        SimpleContainer box = new SimpleContainer(27);
        for (int i = 0; i < in.length; i++) box.setItem(i, in[i]);
        c.hands.boxes.put(p, box);
        return box;
    }

    boolean stands(BlockPos p) { return c.level.getBlockState(p).is(net.minecraft.world.level.block.Blocks.SHULKER_BOX); }

    /** The run's looks at the recorded containers, until it goes on to something else. */
    void lookAtAll(GatherRun r) {
        for (int i = 0; i < 6; i++) {
            if (!(r.bulk.before(c.mc, r.plan(c.mc)) instanceof Bulk.Check check)) return;
            assertEquals("ok", c.play(check, 200), r.log.toString());
        }
        fail("still looking: " + r.log);
    }

    static boolean said(GatherRun r, String part) { return r.log.stream().anyMatch(l -> l.contains(part)); }

    /** The check's first finding: the box removed and a player's put in the same cell. */
    @Test void aPlayersBoxPutWhereTheBotsStoodIsNeitherOpenedToTakeNorBroken() {
        BlockPos at = new BlockPos(2, 64, 0);
        record("box", at, Map.of("cobblestone", 64));
        SimpleContainer theirs = standingBox(at, new ItemStack(Items.DIAMOND, 3));
        carry(0, Items.CHEST, 1);
        GatherRun r = run(40, null);
        assertEquals("ok", job(r.bulk.before(c.mc, r.plan(c.mc))), r.log.toString());
        assertTrue(stands(at), r.log.toString());
        assertEquals(3, theirs.countItem(Items.DIAMOND));
        assertNull(r.bulk.out);
        assertNull(r.storage.box(at));
        assertTrue(said(r, "leaving the container at 2, 64, 0 alone"), r.log.toString());
    }

    @Test void anEmptyBoxFromARunBeforeIsLeft() {
        BlockPos at = new BlockPos(2, 64, 0);
        record("box", at, Map.of());
        standingBox(at);
        carry(0, Items.CHEST, 1);
        GatherRun r = run(40, null);
        assertEquals("ok", job(r.bulk.before(c.mc, r.plan(c.mc))), r.log.toString());
        assertTrue(stands(at), r.log.toString());
        assertTrue(said(r, "it is empty"), r.log.toString());
    }

    /** The second finding: any container at a recorded cell was taken for the bot's cache. */
    @Test void aPlayersChestAtARecordedCellIsNeitherTakenFromNorFilled() {
        BlockPos cache = new BlockPos(4, 64, 4), depot = new BlockPos(8, 64, 4);
        SimpleContainer a = c.chest(cache), b = c.chest(depot);
        a.setItem(0, new ItemStack(Items.COBBLESTONE, 64));
        b.setItem(0, new ItemStack(Items.DIRT, 5));
        record("cache", cache, Map.of("cobblestone", 640));
        record("depot", depot, Map.of("cobblestone", 128));
        carry(0, Items.CHEST, 1);
        GatherRun r = run(40, null);
        assertFalse(mcbc.Driver.supplies.contains(depot), "not a supply container on the ledger's word");
        lookAtAll(r);
        assertNull(r.storage.box(cache), r.log.toString());
        assertNull(r.storage.box(depot), r.log.toString());
        assertEquals(Map.of(), r.bulk.cached());
        assertFalse(mcbc.Driver.supplies.contains(depot));
        assertEquals(64, a.countItem(Items.COBBLESTONE));
        assertEquals(5, b.countItem(Items.DIRT));
        assertEquals(2, rows().size(), "the rows are kept");
        assertEquals(0, r.bulk.failures);
    }

    @Test void theBotsOwnCacheAndSiteChestAreProvenByWhatTheyHold() {
        BlockPos cache = new BlockPos(4, 64, 4), depot = new BlockPos(8, 64, 4);
        c.chest(cache).setItem(0, new ItemStack(Items.COBBLESTONE, 64));
        c.chest(depot).setItem(3, new ItemStack(Items.COBBLESTONE, 32));
        record("cache", cache, Map.of("cobblestone", 64));
        record("depot", depot, Map.of("cobblestone", 32));
        carry(0, Items.CHEST, 1);
        GatherRun r = run(40, null);
        lookAtAll(r);
        assertTrue(r.storage.box(cache).cache, r.log.toString());
        assertTrue(r.storage.box(depot).depot, r.log.toString());
        assertTrue(mcbc.Driver.supplies.contains(depot));
        assertTrue(r.bulk.unproven.isEmpty());
    }

    /** A build short of a registered chest's content (MCB_SUPPLYAGAIN): that chest is given up, the chests bulk filled at the site are not. */
    @Test void aBuildShortOfSuppliesDoesNotGiveUpTheSitesChests() {
        Storage st = new Storage(new BlockPos(0, 64, 0), 0);
        Storage.Box depot = new Storage.Box(home.offset(3, 0, 0), null, "chest"), given = new Storage.Box(home.offset(6, 0, 0), null, "chest");
        for (Storage.Box b : List.of(depot, given)) { b.read = b.reached = b.supply = true; b.items.put(Items.COBBLESTONE, 640); st.boxes.add(b); }
        depot.depot = true;
        GatherRun r = run(80, st);
        assertNotNull(r.bulk);
        assertEquals(List.of(given.where()), r.giveUpSupplies());
        assertTrue(depot.supply);
        assertFalse(given.supply);
    }

    /** A player's chest put beside a cache makes one double chest of the two. */
    @Test void aCacheJoinedIntoADoubleChestIsLeft() {
        BlockPos at = new BlockPos(4, 64, 4);
        c.chest(at).setItem(0, new ItemStack(Items.COBBLESTONE, 64));
        c.level.blocks.put(at, net.minecraft.world.level.block.Blocks.CHEST.defaultBlockState()
            .setValue(net.minecraft.world.level.block.ChestBlock.TYPE, net.minecraft.world.level.block.state.properties.ChestType.LEFT));
        record("cache", at, Map.of("cobblestone", 64));
        carry(0, Items.CHEST, 1);
        GatherRun r = run(40, null);
        lookAtAll(r);
        assertNull(r.storage.box(at), r.log.toString());
        assertTrue(said(r, "joined to another chest"), r.log.toString());
    }

    @Test void aChestPutInACachesPlaceDuringTheRunIsNotFilled() {
        Storage st = new Storage(new BlockPos(0, 64, 0), 0);
        Storage.Box known = cache(st, cacheAt, 2);
        GatherRun r = run(40, st);
        r.storage.boxes.add(known);   // (the run's own cache, put down and filled by it)
        SimpleContainer theirs = c.chest(cacheAt);
        theirs.setItem(0, new ItemStack(Items.DIAMOND, 3));
        for (int i = 1; i < 33; i++) carry(i, Items.COBBLESTONE, 64);
        carry(0, Items.CHEST, 1);
        r.bulk.before(c.mc, r.plan(c.mc));
        assertEquals("ok", c.play(r.bulk.new Deposit(known), 200), r.log.toString());
        assertEquals(3, theirs.countItem(Items.DIAMOND));
        assertEquals(0, theirs.countItem(Items.COBBLESTONE), r.log.toString());
        assertNull(r.storage.box(cacheAt));
        assertEquals(0, r.bulk.failures, "a chest left alone is no failed step");
    }

    @Test void anEmptySiteChestIsNotKnownAcrossAPauseNorAnEmptiedCacheGoneBackTo() {
        BlockPos depot = new BlockPos(8, 64, 4);
        Storage st = new Storage(new BlockPos(0, 64, 0), 0);
        GatherRun r = run(40, st);
        Storage.Box emptied = cache(st, cacheAt, 0);
        assertNull(r.bulk.boxNear(c.me, false), "nothing would tell it is still the bot's");
        c.chest(depot);
        Storage.Box d = new Storage.Box(depot, null, "chest");
        d.read = true; d.depot = true; d.supply = true;
        st.boxes.add(d);
        r.pause(c.mc, "a test");
        r.resume(c.mc);
        assertNull(r.storage.box(depot), r.log.toString());
    }

    /** A box of the bot's standing at 2 64 0, its row, and a run at the job of taking it back. */
    GatherRun.Action takingBack(GatherRun[] out) {
        BlockPos at = new BlockPos(2, 64, 0);
        record("box", at, Map.of("cobblestone", 64));
        standingBox(at, new ItemStack(Items.COBBLESTONE, 64));
        carry(0, Items.CHEST, 1);
        GatherRun r = run(40, null);
        out[0] = r;
        GatherRun.Action a = r.bulk.before(c.mc, r.plan(c.mc));
        for (int i = 0; i < 200 && !c.mc.options.keyAttack.isDown(); i++) c.play(a, 1);
        assertTrue(c.mc.options.keyAttack.isDown(), r.log.toString());
        return a;
    }

    @Test void theAttackIsLetGoWhenKnockedOutOfReach() {
        GatherRun[] r = new GatherRun[1];
        GatherRun.Action a = takingBack(r);
        GatherBaritone.walk = null;
        c.me.at(new BlockPos(30, 64, 0));
        c.play(a, 1);
        assertFalse(c.mc.options.keyAttack.isDown());
        assertNull(AimFree.digTarget);
    }

    @Test void theAttackIsLetGoWhenKnockedOffTheDigForACacheChest() {
        BlockPos stone = new BlockPos(1, 64, 0);
        c.level.blocks.put(stone, net.minecraft.world.level.block.Blocks.STONE.defaultBlockState());
        carry(0, Items.CHEST, 1);
        GatherRun r = run(40, null);
        Bulk.Deposit d = r.bulk.new Deposit(null);
        d.sub = "dig";
        d.digPos = stone;
        for (int i = 0; i < 5; i++) c.play(d, 1);
        assertTrue(c.mc.options.keyAttack.isDown());
        c.me.at(new BlockPos(30, 64, 0));
        c.play(d, 1);
        assertFalse(c.mc.options.keyAttack.isDown());
    }

    @Test void aBrokenBoxStaysOnTheLedgerUntilItIsInTheInventory() {
        GatherRun[] r = new GatherRun[1];
        GatherRun.Action a = takingBack(r);
        c.level.blocks.put(new BlockPos(2, 64, 0), net.minecraft.world.level.block.Blocks.AIR.defaultBlockState());   // (broken; the item still lies there)
        for (int i = 0; i < 5; i++) assertNull(c.play(a, 1));
        assertEquals(1, rows().size(), "a run stopped here looks for it again");
        assertEquals(Map.of("cobblestone", 64), rows().get(0).items());
    }

    /** From a run before: broken and not picked up. A box lying there is gone for only if it holds what that one held. */
    @Test void onlyTheDroppedBoxThatHoldsWhatItHeldIsGoneFor() {
        BlockPos at = new BlockPos(2, 64, 0), theirs = new BlockPos(5, 64, 0), ours = new BlockPos(2, 64, 3);
        record("box", at, Map.of("cobblestone", 640));
        carry(0, Items.CHEST, 1);
        GatherRun r = run(40, null);
        List<BlockPos> walks = new java.util.ArrayList<>();
        GatherBaritone.walk = walks::add;
        c.level.lying = new java.util.ArrayList<>(List.of(dropped(theirs, shulker(Items.DIAMOND, 1))));
        GatherRun.Action a = r.bulk.before(c.mc, r.plan(c.mc));
        for (int i = 0; i < 60; i++) c.play(a, 1);
        assertEquals(List.of(), walks, r.log.toString());
        c.level.lying.add(dropped(ours, shulker(Items.COBBLESTONE, 10)));
        for (int i = 0; i < 40; i++) c.play(a, 1);
        assertEquals(java.util.Set.of(ours), java.util.Set.copyOf(walks), r.log.toString());
    }

    net.minecraft.world.entity.item.ItemEntity dropped(BlockPos p, ItemStack stack) {
        var e = new net.minecraft.world.entity.item.ItemEntity(c.level, p.getX() + 0.5, p.getY(), p.getZ() + 0.5, stack);
        e.setItem(stack);
        return e;
    }

    @Test void anotherBotsBoxRowIsNotTakenOffByThisOne() {
        BlockPos at = new BlockPos(2, 64, 0);
        new Ledger(Path.of(Bulk.ledgerPath)).put(new Ledger.Cache(Ledger.id("", 2, 64, 0), "partner", BUILD, "box", "", 2, 64, 0, Map.of("cobblestone", 64), 1));
        carry(0, Items.CHEST, 1);
        GatherRun r = run(40, null);
        assertNull(r.storage.box(at));
        assertEquals(1, rows().size(), "it may be on its way into the partner's inventory");
    }

    @Test void aRunStartedAgainFindsItsCaches() {
        BlockPos at = new BlockPos(4, 64, 4);
        SimpleContainer box = c.chest(at);
        box.setItem(0, new ItemStack(Items.COBBLESTONE, 64));
        new Ledger(Path.of(Bulk.ledgerPath)).put(
            new Ledger.Cache(Ledger.id("", 4, 64, 4), "me", "test@101,64,1", "cache", "", 4, 64, 4, Map.of("cobblestone", 64), 1),
            new Ledger.Cache(Ledger.id("", 9, 64, 9), "me", "test@101,64,1", "cache", "", 9, 64, 9, Map.of("cobblestone", 640), 1));
        GatherRun r = run(10, null);   // (under a load: a bulk run all the same, having caches)
        assertNotNull(r.bulk);
        assertEquals(Map.of("cobblestone", 64), r.bulk.cached(), r.log.toString());
        assertEquals(1, new Ledger(Path.of(Bulk.ledgerPath)).read().size(), "the cache that is gone is off the ledger");
    }
}
