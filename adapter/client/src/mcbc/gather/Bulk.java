package mcbc.gather;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import mcb.gather.Plan;
import mcb.gather.Step;
import mcb.gather.StockPlan;
import mcb.gather.bulk.Book;
import mcb.gather.bulk.Ledger;
import mcb.gather.bulk.LoadRule;
import mcb.gather.bulk.Ownership;
import mcb.gather.bulk.Proof;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.phys.Vec3;

/**
 * Bulk gathering, for builds whose material is more than one inventory load (below that nothing changes). The run goes
 * for a load's worth at a time ({@link LoadRule#batch}) and puts it into a chest near the dig (near the build site,
 * into a chest at the site); so it does whenever the inventory is nearly full. What the caches hold counts towards the
 * goal. When everything is carried or cached, the caches are opened to the plan, and the run's own hauling for more
 * than one load (the chest at the build site, load by load) brings it all over. Every cache is written to the ledger
 * on disk ({@link Ledger}), so a run started again finds it. No container is used on the ledger's word alone: it is
 * opened and asked about ({@link Ownership}) first, and every time after; in doubt it is left alone, and said so.
 *
 * <p>Off unless asked for (no build of real size has run with the defaults, and the defaults are the player's to change):
 * a run is then as without this class, carried shulker boxes and a ledger on disk included.
 *
 * <p>System properties: {@code mcbc.bulk} = off (default) | auto (above the size threshold) | on (any size);
 * {@code mcbc.bulkMinSlots} (24); {@code mcbc.bulkBatchSlots} (16); {@code mcbc.bulkFullFree} (4);
 * {@code mcbc.bulkSiteR} (30); {@code mcbc.ledger} = the ledger file (default {@code <game dir>/mcb/gather-ledger.tsv}).
 */
final class Bulk {
    static String mode = System.getProperty("mcbc.bulk", "off");
    static int minSlots = Integer.getInteger("mcbc.bulkMinSlots", LoadRule.LOAD_SLOTS);
    /** Slots of the goal gathered before it is put away. */
    static int batchSlots = Integer.getInteger("mcbc.bulkBatchSlots", 16);
    /** Deposit when the inventory has this few free slots left (tests: higher, to fill caches on a small build). */
    static int fullFree = Integer.getInteger("mcbc.bulkFullFree", 4);
    /** Within this of the build site, material goes straight into a chest at the site (tests: small). */
    static int siteR = Integer.getInteger("mcbc.bulkSiteR", 30);
    static String ledgerPath = System.getProperty("mcbc.ledger", "");
    /** A cache this near (blocks, and this far up or down) is walked to rather than a new one put down. */
    static final int CACHE_R = 32, CACHE_DY = 6;
    /** Deposits that failed in a row after which the step's failure is the run's. */
    private static final int MAX_FAILS = 3;
    /** How a refusal of {@link #doubt} begins. */
    static final String DOUBT = "not proven to be the bot's: ";
    /** Returned by {@link #before} to make the run plan again at once. */
    static final GatherRun.Action REPLAN = new GatherRun.Action() {
        @Override String tick(Minecraft mc) { return GatherRun.OK; }
    };

    final GatherRun run;
    final Ledger ledger;
    final String owner, build, dim;
    /** Everything is gathered: the caches are open to the plan, and go to the site. */
    boolean carrying;
    final java.util.Set<BlockPos> fullBoxes = new java.util.HashSet<>();
    int deposits, cachesPlaced, failures;
    /** {@link ShulkerCache}: boxes filled, failures, and the one out in the world now. */
    int boxFills, boxFails;
    ShulkerCache.Out out;
    private Plan lastPlan;
    /** What of the goal is still neither carried nor cached (of the last plan made while gathering). */
    private Map<String, Integer> rest = Map.of();
    /** What this run has read from the ledger or written to it: only what it changes itself is written again. */
    final Book book = new Book();
    final Ownership ownership = new Proof();
    /** Containers known only from the ledger (or left standing over a pause) that were not opened and proven since. */
    final java.util.Set<BlockPos> unproven = new java.util.LinkedHashSet<>();
    /** Containers left alone, and why: a step that still holds one of these (a hauling under way) is told no again. */
    private final Map<Storage.Box, String> refused = new java.util.IdentityHashMap<>();

    private Bulk(Minecraft mc, GatherRun run, Ledger ledger, String build, String dim) {
        this.run = run;
        this.ledger = ledger;
        this.owner = mc.player.getName().getString();
        this.build = build;
        this.dim = dim;
    }

    static int stackSize(String id) {
        Item i = GameFacts.item(id);
        return i == Items.AIR ? 64 : i.getDefaultMaxStackSize();
    }

    /** The run's bulk layer, or null when the run stays as it was. */
    static Bulk maybe(Minecraft mc, GatherRun run) {
        if (run.storage != null) {   // (a survey used again: the caches of a run before are only what the ledger still says)
            run.storage.cachesClosed = false;
            run.storage.boxes.removeIf(b -> b.cache);
        }
        if (!mode.equals("on") && !mode.equals("auto")) return null;
        Storage.Held h = run.storage == null ? null : run.storage.held();
        // (what storage already holds needs no gathering: a stocked base is the hauling's work, as before)
        Map<String, Integer> need = h == null ? run.goal : LoadRule.less(run.goal, h.all());
        int slots = LoadRule.slots(need, Bulk::stackSize);
        boolean wanted = mode.equals("on") || LoadRule.bulk(slots, minSlots);
        Ledger ledger;
        String build = run.name + "@" + run.origin.getX() + "," + run.origin.getY() + "," + run.origin.getZ() + world(mc), dim = mc.level.dimension() == null ? "" : mc.level.dimension().identifier().getPath();
        List<Ledger.Cache> recorded = new ArrayList<>();
        Path file = ledgerPath.isEmpty() ? (mc.gameDirectory == null ? Path.of("") : mc.gameDirectory.toPath()).resolve("mcb/gather-ledger.tsv") : Path.of(ledgerPath);
        // (boxes a run before this one filled, for a build over a load even when storage now covers most of it; a small build's run ignores boxes as before)
        boolean boxed = LoadRule.bulk(LoadRule.slots(run.goal, Bulk::stackSize), minSlots) && !ShulkerCache.boxed(run, mc.player).isEmpty();
        if (!wanted && !boxed && !java.nio.file.Files.exists(file)) return null;   // (a small build leaves no trace)
        try {
            ledger = new Ledger(file);
            for (Ledger.Cache c : ledger.read()) if (c.build().equals(build) && c.dim().equals(dim) && (c.total() > 0 || c.role().equals("box"))) recorded.add(c);
        } catch (RuntimeException e) {
            run.note("  ledger not readable (" + e + "): no bulk gathering");
            return null;
        }
        if (!wanted && !boxed && recorded.isEmpty()) return null;
        Bulk b = new Bulk(mc, run, ledger, build, dim);
        if (run.storage == null) run.storage = new Storage(run.origin, 0);
        run.storage.cachesClosed = true;
        run.note("bulk gathering: " + slots + " slots of material to get; it is put into chests at the dig, then carried to the site; ledger " + ledger.file);
        b.load(mc, recorded);
        return b;
    }

    /** "@" and the world's name (single player) or the server's address: one ledger file serves one game folder. */
    private static String world(Minecraft mc) {
        try {
            if (mc.getSingleplayerServer() != null) return "@" + mc.getSingleplayerServer().getWorldData().getLevelName();
            return mc.getCurrentServer() != null ? "@" + mc.getCurrentServer().ip : "";
        } catch (RuntimeException e) { return ""; }
    }

    // ------------------------------------------------------------------------------------------------------ ledger

    /**
     * The caches and site chests a run before this one recorded for this build. None of them is the bot's yet: each is
     * opened and proven ({@link Check}, or the box's taking back) before it counts for more than the plan's next look.
     */
    private void load(Minecraft mc, List<Ledger.Cache> recorded) {
        for (Ledger.Cache c : recorded) {
            BlockPos p = new BlockPos(c.x(), c.y(), c.z());
            boolean depot = c.role().equals("depot"), isBox = c.role().equals("box"), mine = c.owner().equals(owner);
            boolean air = mc.level.hasChunkAt(p) && Storage.kind(mc.level.getBlockState(p)) == null;
            // (its own box, broken and not picked up when the run ended: it may still lie there)
            boolean lying = air && isBox && mine && ShulkerCache.on && c.total() > 0;
            // (another bot's box may be on its way into its inventory: its row is that bot's to take off)
            if (air && isBox && (!mine || !ShulkerCache.on)) continue;
            if (air && !lying) {
                run.note("  from the ledger: the " + c.role() + " at " + p.toShortString() + " is gone");
                try { book.remove(ledger, c.id()); } catch (RuntimeException e) { run.note("  ledger not written: " + e); }
                continue;
            }
            // (what the ledger says, not what a survey saw: that is what the container has to show)
            Storage.Box b = new Storage.Box(p, null, isBox ? "shulker_box" : "chest");
            for (var e : c.items().entrySet()) { Item i = GameFacts.item(e.getKey()); if (i != Items.AIR) b.items.merge(i, e.getValue(), Integer::sum); }
            b.read = true;
            run.storage.boxes.removeIf(o -> o.at(p));
            run.storage.boxes.add(b);
            if (depot) b.depot = b.supply = true;
            else b.cache = true;
            unproven.add(p);
            book.loaded(row(b, c.owner(), c.updated()));
            // (a shulker box a run before this one did not get back: its own bot goes for it)
            if (isBox && mine && ShulkerCache.on && out == null) {
                out = new ShulkerCache.Out(p, ShulkerCache.boxesCarried(mc.player) + 1);
                out.box = b;
                out.left.putAll(b.items);
                if (lying) b.skipped = ShulkerCache.LYING;
            }
            run.note("  from the ledger: " + c.role() + " of " + c.owner() + " at " + p.toShortString() + " with " + c.total() + " items");
        }
    }

    // ------------------------------------------------------------------------------------------------------ ownership

    /** Asked with the container's menu open: null, or why it is left alone (and then it is, from here on). */
    String doubt(Storage.Box box, Minecraft mc, AbstractContainerMenu m) {
        if (refused.containsKey(box)) return DOUBT + refused.get(box);
        if (!box.cache && !box.depot) return null;
        BlockState s = mc.level.getBlockState(box.pos);
        boolean joined = s.getBlock() instanceof ChestBlock && s.getValue(ChestBlock.TYPE) != ChestType.SINGLE;
        int foreign = 0;
        for (int i = 0; i < Chests.boxSlots(m); i++) { var stack = m.getSlot(i).getItem(); if (!stack.isEmpty() && !mcbc.SupplyStock.plain(stack)) foreign++; }
        String why = ownership.doubt(new Ownership.Container(Ledger.id(dim, box.pos.getX(), box.pos.getY(), box.pos.getZ()), box.kind, Storage.kind(s), joined,
            ids(box.items), ids(Chests.contents(m)), foreign, !unproven.contains(box.pos)));
        if (why == null) return null;
        leave(box, why);
        return DOUBT + why;
    }

    static Map<String, Integer> ids(Map<Item, Integer> items) {
        Map<String, Integer> out = new java.util.TreeMap<>();
        for (var e : items.entrySet()) if (e.getValue() > 0) out.merge(GameFacts.id(e.getKey()), e.getValue(), Integer::sum);
        return out;
    }

    private void proven(Storage.Box box) {
        unproven.remove(box.pos);
        if (box.depot) mcbc.SupplyBook.addOwn(box.pos);
    }

    /** No longer storage, nor a supply container; its ledger row stays as it is. */
    private void leave(Storage.Box box, String why) {
        refused.put(box, why);
        run.storage.boxes.remove(box);
        unproven.remove(box.pos);
        if (box.depot) mcbc.Driver.supplies.remove(box.pos);
        if (out != null && out.box == box) abandonBox();
        run.note("  leaving the container at " + box.pos.toShortString() + " alone: " + why);
        run.say("leaving the container at " + box.pos.toShortString() + " alone: " + why + ". If it is the bot's, take what you want from it.");
        if (carrying && !box.items.isEmpty()) {   // (what it held is got again)
            carrying = false;
            run.storage.cachesClosed = true;
        }
    }

    /** After a pause the world may be another one: a box standing out is asked anew, and an empty site chest is no longer known. */
    void unwatched() {
        for (Storage.Box b : new ArrayList<>(run.storage.boxes))
            if (b.depot && b.items.isEmpty()) leave(b, "it is empty and the run was paused, so nothing tells whose it is");   // (an empty cache is never gone back to)
        if (out != null) unproven.add(out.pos);
    }

    /** Opens a container the ledger records; it counts as the bot's only if it proves to be. */
    final class Check extends GatherRun.Action {
        final Storage.Box box;
        private Object visit;

        Check(Storage.Box box) { this.box = box; }

        @Override String tick(Minecraft mc) {
            if (mc.level.hasChunkAt(box.pos) && Storage.kind(mc.level.getBlockState(box.pos)) == null) {
                GatherWalk.cancel();
                leave(box, "there is no container now");
                return GatherRun.OK;
            }
            if (visit == null) visit = run.visit(box);
            String r = run.visitTick(visit, mc);   // (asks {@link #doubt} once the menu is open)
            if (r == null) return null;
            if (mc.player.containerMenu != mc.player.inventoryMenu) mc.player.closeContainer();
            GatherWalk.cancel();
            if (r.equals(GatherRun.OK)) proven(box);
            else if (run.storage.boxes.contains(box)) leave(box, r);   // (not opened: not proven either)
            return GatherRun.OK;
        }

        @Override void stop(Minecraft mc) {
            GatherWalk.cancel();
            if (mc.player != null && mc.player.containerMenu != mc.player.inventoryMenu) mc.player.closeContainer();
        }

        @Override boolean placeOk() { return ++t > 20 * 45; }

        @Override public String toString() { return "looking whether the container at " + box.pos.toShortString() + " is the bot's"; }
    }

    /** Writes the caches and site chests this run has changed to the ledger ({@link Book}). */
    void sync() {
        List<Ledger.Cache> now = new ArrayList<>();
        List<String> gone = new ArrayList<>();
        long ms = System.currentTimeMillis();
        for (Storage.Box b : run.storage.boxes) {
            if (!b.cache && !b.depot) continue;
            if ("it is gone".equals(b.skipped)) gone.add(Ledger.id(dim, b.pos.getX(), b.pos.getY(), b.pos.getZ()));
            else now.add(row(b, owner, ms));
        }
        try { book.write(ledger, now, gone); } catch (RuntimeException e) { run.note("  ledger not written: " + e); }
    }

    /** The ledger's row of a container as the run has it. */
    private Ledger.Cache row(Storage.Box b, String who, long ms) {
        Map<String, Integer> items = new java.util.TreeMap<>();
        for (var e : b.items.entrySet()) items.put(GameFacts.id(e.getKey()), e.getValue());
        String role = b.depot ? "depot" : b.kind.equals("shulker_box") ? "box" : "cache";
        return new Ledger.Cache(Ledger.id(dim, b.pos.getX(), b.pos.getY(), b.pos.getZ()), who, build, role, dim, b.pos.getX(), b.pos.getY(), b.pos.getZ(), items, ms);
    }

    // ------------------------------------------------------------------------------------------------------- planning

    /** A box taken back into the inventory: no longer storage. */
    void forget(Storage.Box box) {
        ShulkerCache.forget(this, box);
    }

    /** The box out in the world can't be had: it stays in the ledger as a cache the hauling takes from. */
    void abandonBox() {
        out = null;
        BaseGuard.ownBox = null;
    }

    /** What the caches and the carried shulker boxes hold, by item id. */
    Map<String, Integer> cached() {
        LocalPlayer p = Minecraft.getInstance().player;
        Map<String, Integer> all = new HashMap<>(p == null ? Map.of() : ShulkerCache.boxed(run, p));
        for (Storage.Box b : run.storage.boxes)
            if (b.cache && !b.depot && b.usable()) for (var e : b.items.entrySet()) all.merge(GameFacts.id(e.getKey()), e.getValue(), Integer::sum);
        return all;
    }

    /**
     * The plan of a round while gathering: the goal less the supply containers' and the caches' part, a load of it.
     * Null once the run is carrying (the run plans as it always does, the caches among the storage).
     */
    Plan plan(Minecraft mc, Map<String, Integer> have, java.util.Set<String> near, java.util.Set<String> seen) {
        if (carrying) return null;
        Storage.Held h = run.storage.held();   // (the caches are not among them)
        StockPlan.Split sp = StockPlan.split(run.withTemp(mc, have, seen), h.supplyHas(), h.all());
        Map<String, Integer> need = LoadRule.less(sp.goal(), cached());
        need.keySet().removeAll(run.cannot.keySet());
        rest = LoadRule.less(need, have);
        Map<String, Integer> free = new HashMap<>();
        for (var e : need.entrySet()) free.put(e.getKey(), Math.min(have.getOrDefault(e.getKey(), 0), LoadRule.keep(e.getKey())) + sp.stored().getOrDefault(e.getKey(), 0));
        Map<String, Integer> batch = LoadRule.batch(need, free, Bulk::stackSize, batchSlots);
        Map<String, Integer> goal = new LinkedHashMap<>();
        if (!rest.isEmpty()) goal.put("chest", Math.max(1, batch.getOrDefault("chest", 0)));   // (made first: at hand when it is needed)
        batch.forEach(goal::putIfAbsent);
        Plan p = run.facts.planner.plan(goal, have, sp.stored(), near, seen);
        // what this load can't get is left out from here on, so that it does not hold the later loads back
        Map<String, String> lost = new LinkedHashMap<>(p.cannot());
        lost.keySet().removeIf(k -> k.equals("chest") || !batch.containsKey(k));
        if (lost.isEmpty()) return p;
        run.cannot.putAll(lost);
        return plan(mc, have, near, seen);
    }

    // ------------------------------------------------------------------------------------------------------- rounds

    /**
     * Each round, before the plan's own step: the action bulk gathering wants instead (a deposit), {@link #REPLAN},
     * or null to go on with the plan.
     */
    GatherRun.Action before(Minecraft mc, Plan plan) {
        sync();
        lastPlan = plan;
        LocalPlayer p = mc.player;
        int free = Chests.freeSlots(p);
        // a box it set down and was called away from (lava, a pause, a restart): taken back first (with no slot free for
        // it, a deposit comes first)
        if (out != null) {
            if (ShulkerCache.boxesCarried(p) >= out.want) {   // (it is with us after all)
                if (out.box != null) forget(out.box);
                abandonBox();
            } else if (free > 0) return new ShulkerCache.Job(this, ShulkerCache.Task.TAKE_BACK, null);
        }
        for (BlockPos q : unproven) {   // (the box out in the world is asked when it is taken back)
            Storage.Box b = run.storage.box(q);
            if (b != null && (out == null || !q.equals(out.pos))) return new Check(b);
        }
        if (run.depotGoal != null) return null;   // (the chests for the site are being made)
        boolean full = free <= fullFree;
        boolean taking = !plan.done() && plan.first() instanceof Step.Take;
        Map<Item, Integer> give = depositable(p, plan);
        if (!carrying) {
            boolean goalSpare = give.keySet().stream().anyMatch(i -> run.goal.containsKey(GameFacts.id(i)));
            if (plan.done()) {
                Map<String, Integer> missing = new LinkedHashMap<>(rest);
                missing.keySet().removeAll(plan.cannot().keySet());
                if (!missing.isEmpty()) {   // this load is in: put away, then the next one
                    if (goalSpare) return deposit(p);
                    return fails("more to get, but nothing carried can be put away");
                }
                Map<String, Integer> cached = cached();
                if (run.goal.keySet().stream().noneMatch(cached::containsKey)) return null;
                // (the site's chests are made with room in the inventory)
                if (free < 9 && failures < MAX_FAILS && worth(give)) return deposit(p);
                carrying = true;
                run.storage.cachesClosed = false;
                run.note("transport: everything is gathered; " + slots(cached) + " stacks in caches go to the build site");
                return REPLAN;
            }
            // (also before a take from storage, which needs the room)
            if (full && failures < MAX_FAILS && worth(give)) return deposit(p);
            return null;
        }
        int boxStacks = out == null ? ShulkerCache.stacks(run, p) : 0;
        if (boxStacks > 0 || taking) {
            // more than one load: the site's chests have to take all of it (and what the carried boxes hold)
            int stacks = LoadRule.slots(plan.take(), Bulk::stackSize);
            if (boxStacks == 0 && stacks <= free - 3) return null;
            stacks = boxStacks + (stacks <= free - 3 ? 0 : stacks);
            int room = 0;
            for (Storage.Box d : run.storage.boxes) if (d.depot && d.usable()) room += 27 - slotsUsed(d);
            if (room >= stacks) {
                if (boxStacks == 0) return null;
                if (free < 2) return worth(give) ? deposit(p) : fails("no room in the inventory to empty a shulker box");
                return new ShulkerCache.Job(this, ShulkerCache.Task.UNLOAD, ShulkerCache.loaded(run, p));
            }
            boolean first = run.storage.boxes.stream().noneMatch(b -> b.depot && b.usable());
            int chests = Math.max(1, Math.min(6, (stacks - room + 26) / 27));
            if (run.noDepot) return boxStacks > 0 ? fails("no chest at the build site to empty the shulker boxes into") : null;
            run.depotGoal = new LinkedHashMap<>(Map.of("chest", chests));
            run.note("transport: " + stacks + " stacks to the site" + (first ? "" : ", room for " + room) + ": " + chests + " chest(s) for the site first");
            return REPLAN;
        }
        // (gathering what a cache lost: its full inventory goes to the site, not back into a cache)
        if (!plan.done() && full && failures < MAX_FAILS && worth(give)) return deposit(p);
        return null;
    }

    private static int slots(Map<String, Integer> items) { return LoadRule.slots(items, Bulk::stackSize); }

    static int slotsUsed(Storage.Box b) {
        int n = 0;
        for (var e : b.items.entrySet()) n += (e.getValue() + e.getKey().getDefaultMaxStackSize() - 1) / e.getKey().getDefaultMaxStackSize();
        return n;
    }

    private static boolean worth(Map<Item, Integer> give) {
        Map<String, Integer> ids = new HashMap<>();
        give.forEach((i, n) -> ids.merge(GameFacts.id(i), n, Integer::sum));
        return LoadRule.worthDeposit(ids, Bulk::stackSize);
    }

    /** A gather step stops for this: the inventory is nearly full and a deposit would free a slot's worth. */
    boolean full(LocalPlayer p) {
        return run.depotGoal == null && failures < MAX_FAILS && lastPlan != null && Chests.freeSlots(p) <= fullFree && worth(depositable(p, lastPlan));
    }

    /** {@link #depositable(LocalPlayer, Plan)} with the plan of this round. */
    Map<Item, Integer> depositable(LocalPlayer p) { return depositable(p, lastPlan); }

    /** What may go into a cache now: all carried but what the plan's steps use, what {@link LoadRule#keep} says, tools,
     *  food, boxes and what the player had at the start. What is not the goal's (stone kinds, gravel) is put away too. */
    Map<Item, Integer> depositable(LocalPlayer p, Plan plan) {
        Map<String, Integer> uses = new HashMap<>();
        for (Step s : plan.steps()) {
            if (s instanceof Step.Craft c) c.uses().forEach((i, n) -> uses.merge(strip(i), n, Integer::sum));
            else if (s instanceof Step.Smelt sm) { sm.uses().forEach((i, n) -> uses.merge(strip(i), n, Integer::sum)); uses.merge(strip(sm.fuel()), sm.fuelCount(), Integer::sum); }
        }
        Map<Item, Integer> out = new LinkedHashMap<>();
        for (var e : LoadRule.spare(GatherRun.carried(p), uses).entrySet()) {
            Item item = GameFacts.item(e.getKey());
            if (item == Items.AIR || run.personal.contains(Item.getId(item))) continue;
            var sample = item.getDefaultInstance();
            if (sample.isDamageableItem() || !run.goal.containsKey(e.getKey()) && (sample.has(DataComponents.FOOD) || e.getKey().endsWith("shulker_box"))) continue;
            out.put(item, e.getValue());
        }
        return out;
    }

    private static String strip(String id) { return id.startsWith("minecraft:") ? id.substring(10) : id; }

    // ---------------------------------------------------------------------------------------------------- deposit

    /** Where the load goes: a chest at the site when near it (or carrying), else a cache near by or a new one here. */
    private GatherRun.Action deposit(LocalPlayer p) {
        boolean site = carrying || Math.sqrt(p.blockPosition().distSqr(run.home)) <= siteR;
        // (the build's items go into a carried shulker box while one has room)
        if (!site && out == null && boxFails < ShulkerCache.MAX_FAILS) {
            var box = ShulkerCache.toFill(run, p, ShulkerCache.goalOnly(run, depositable(p)));
            if (box != null) return new ShulkerCache.Job(this, ShulkerCache.Task.FILL, box);
        }
        Storage.Box box = boxNear(p, site);
        if (site && box == null) {
            if (run.noDepot) return carrying ? fails("no chest at the build site to put a load into") : new Deposit(null);
            run.depotGoal = new LinkedHashMap<>(Map.of("chest", 1));
            run.note("  a load for the build site: a chest there first");
            return REPLAN;
        }
        return new Deposit(box);
    }

    /** A site chest, or a cache within reach of a walk, that still has room; else null. */
    Storage.Box boxNear(LocalPlayer p, boolean site) {
        Storage.Box best = null;
        double bd = Double.MAX_VALUE;
        for (Storage.Box b : run.storage.boxes) {
            // (an emptied cache is not gone back to: nothing would tell it is still the bot's)
            if (!b.usable() || fullBoxes.contains(b.pos) || !(site ? b.depot : b.cache && !b.depot && !b.items.isEmpty())) continue;
            double d = b.pos.distSqr(p.blockPosition());
            // (one well above or below - the bot down a pit it dug, the cache at the top - is no "near": a new one here)
            if (!site && (d > (double) CACHE_R * CACHE_R || Math.abs(b.pos.getY() - p.getBlockY()) > CACHE_DY)) continue;
            if (d < bd) { bd = d; best = b; }
        }
        return best;
    }

    private GatherRun.Action fails(String why) {
        return new GatherRun.Action() {
            @Override String tick(Minecraft mc) { return why; }
        };
    }

    /** Puts what {@link #depositable} allows into {@code box}, or into a chest it first puts down here. */
    final class Deposit extends GatherRun.Action {
        Storage.Box box;
        String sub;
        BlockPos spot, digPos;
        int walkT, placeT, holdWait, misses, digs;
        boolean roamed;
        private Object visit;

        Deposit(Storage.Box box) {
            this.box = box;
            this.sub = box != null ? "visit" : "place";
        }

        @Override String tick(Minecraft mc) {
            LocalPlayer p = mc.player;
            switch (sub) {
                case "place" -> {
                    if (GatherRun.count(p, Items.CHEST) == 0) { failures++; return "no chest carried for the cache"; }
                    spot = run.placeSpot(mc, true, c -> !mc.level.getBlockState(c.above()).isRedstoneConductor(mc.level, c.above()));
                    if (spot == null) {
                        // no room for a chest where it stands (the bottom of its own shaft): a block beside it is broken, else back towards the site
                        if (digs < 3 && (digPos = run.digSpot(mc)) != null) { digs++; placeT = 0; sub = "dig"; return null; }
                        if (!roamed) { roamed = true; walkT = 0; sub = "roam"; return null; }
                        failures++;
                        return "no room for a cache chest";
                    }
                    if (!GatherRun.hold(mc, s -> s.is(Items.CHEST))) return "no chest at hand for the cache";
                    if (holdWait++ < 2) return null;
                    holdWait = 0;
                    GatherRun.useOn(mc, spot.below(), Direction.UP);
                    sub = "placed";
                    placeT = 0;
                    return null;
                }
                case "dig" -> {
                    // (knocked out of reach: the attack is let go, or it would break whatever is looked at)
                    if (mc.level.getBlockState(digPos).isAir() || !GatherRun.inReach(p, digPos) || ++placeT > 200) {
                        mc.options.keyAttack.setDown(false);
                        AimFree.digTarget = null;
                        if (placeT > 200) run.badSpots.add(digPos);
                        sub = "place";
                        return null;
                    }
                    if (placeT == 1) GatherRun.holdBestTool(mc, mc.level.getBlockState(digPos));
                    AimFree.digTarget = digPos;
                    Direction face = GatherRun.facing(p, digPos);
                    GatherRun.lookAt(p, Vec3.atCenterOf(digPos).add(face.getStepX() * 0.5, face.getStepY() * 0.5, face.getStepZ() * 0.5));
                    mc.options.keyAttack.setDown(placeT > 2);
                    return null;
                }
                case "roam" -> {
                    if (walkT++ == 0) GatherWalk.walkXZ(run.home.getX(), run.home.getZ());
                    if (walkT > 20 * 60 || walkT > 40 && walkT % 10 == 0 && run.placeSpot(mc, true) != null) { GatherWalk.cancel(); sub = "place"; }
                    return null;
                }
                case "placed" -> {
                    if (mc.level.getBlockState(spot).getBlock() instanceof ChestBlock) {
                        box = new Storage.Box(spot, null, "chest");
                        box.cache = true;
                        box.read = true;
                        run.storage.boxes.add(box);
                        cachesPlaced++;
                        run.note("  a cache at " + spot.toShortString());
                        sync();
                        sub = "visit";
                        return null;
                    }
                    if (++placeT > 20) {
                        run.badSpots.add(spot);
                        sub = "place";
                        if (++misses > 6) { failures++; return "could not put a cache chest down"; }
                    }
                    return null;
                }
                default -> {
                    if (visit == null) visit = run.visit(box);
                    String r = run.visitTick(visit, mc);
                    if (r == null) return null;
                    if (r.startsWith(DOUBT)) {
                        if (p.containerMenu != p.inventoryMenu) p.closeContainer();
                        return GatherRun.OK;   // (left alone: the next round picks another, or puts one down)
                    }
                    if (!r.equals(GatherRun.OK)) {
                        // (its content still counts: only no more goes into it)
                        fullBoxes.add(box.pos);
                        run.note("  cache " + box.where() + ": " + r);
                        if (p.containerMenu != p.inventoryMenu) p.closeContainer();
                        return ++failures < MAX_FAILS ? GatherRun.OK : "cannot put a load into a chest: " + r;
                    }
                    AbstractContainerMenu m = p.containerMenu;
                    int n = Chests.boxSlots(m), put = 0;
                    boolean roomOut = false;
                    for (var e : depositable(p, lastPlan).entrySet()) {
                        int moved = Chests.move(mc, m, n, m.slots.size(), 0, n, e.getKey(), e.getValue());
                        put += moved;
                        if (moved < e.getValue() && Chests.room(m, 0, n, e.getKey()) == 0) roomOut = true;
                    }
                    box.items.clear();
                    box.items.putAll(Chests.contents(m));
                    box.atMs = System.currentTimeMillis();
                    p.closeContainer();
                    GatherWalk.cancel();
                    if (roomOut || slotsUsed(box) >= 27) fullBoxes.add(box.pos);
                    run.note("  put " + put + " items into the " + (box.depot ? "site chest" : "cache") + " at " + box.pos.toShortString() + " (" + slotsUsed(box) + "/27 slots)");
                    sync();
                    if (put > 0) { deposits++; failures = 0; return GatherRun.OK; }
                    failures++;
                    return roomOut ? GatherRun.OK : "nothing went into the cache";
                }
            }
        }

        @Override void stop(Minecraft mc) {
            GatherWalk.cancel();
            if ("dig".equals(sub)) { mc.options.keyAttack.setDown(false); AimFree.digTarget = null; }
            if (mc.player != null && mc.player.containerMenu != mc.player.inventoryMenu) mc.player.closeContainer();
        }

        /** Scaffolding (out of the pit it dug, up to the cache) only once 45 s of walking have not got it there. */
        @Override boolean placeOk() { return ++t > 20 * 45; }

        @Override public String toString() { return "putting a load into a chest"; }
    }

    /** For {@link GatherRun#describe()}. */
    Map<String, Object> describe() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("deposits", deposits);
        m.put("cachesPlaced", cachesPlaced);
        m.put("carrying", carrying);
        m.put("boxFills", boxFills);
        m.put("boxFails", boxFails);
        m.put("cached", cached());
        m.put("ledger", ledger.file.toString());
        return m;
    }
}
