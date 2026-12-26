package mcbc.gather;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import mcb.gather.bulk.Ledger;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Carried shulker boxes as bulk gathering's portable cache. At the dig, a load goes into a carried box: set it down, move
 * the build's items in, break it, pick it up. At the site, each box is set down again, emptied into the site's chests and
 * taken back, so the player keeps the boxes and the builder's supply is chests, as before.
 *
 * <p>A box is used only if it is empty or holds nothing but the build's own items (another box of the player's is never
 * touched). The one box standing in the world is tracked in {@link Out} until it is back in the inventory: whatever
 * interrupts (lava, a pause, a restart) it is gone back for first. What the carried boxes hold counts towards the goal; it
 * is read from the items themselves each time, so there is no book to get out of step. A box that stands in the world is in
 * {@link Storage} and the ledger like any cache until it is back in the inventory. {@code -Dmcbc.bulkShulker=false} turns
 * all of it off.</p>
 */
final class ShulkerCache {
    private ShulkerCache() { }

    static boolean on = !"false".equals(System.getProperty("mcbc.bulkShulker"));
    static final int SLOTS = 27;
    /** {@link Storage.Box#skipped} of a box that is broken and not picked up yet: nothing to open there. */
    static final String LYING = "lying on the ground";
    /** Failed fills after which no more boxes are filled in this run (the chest caches carry on). */
    static final int MAX_FAILS = 3;

    static boolean isBox(ItemStack s) { return s.getItem() instanceof BlockItem b && b.getBlock() instanceof ShulkerBoxBlock; }

    static List<ItemStack> inside(ItemStack box) {
        var cc = box.get(DataComponents.CONTAINER);
        return cc == null ? List.of() : cc.nonEmptyItemCopyStream().toList();
    }

    /** A carried box this run may use. */
    static boolean ours(GatherRun run, ItemStack s) {
        if (!isBox(s) || run.goal.containsKey(GameFacts.id(s.getItem()))) return false;   // (a box the build itself wants is material)
        // (by item, as Chests.move picks them: a named stack of a goal item must not make the box disown itself)
        for (ItemStack in : inside(s)) if (!run.goal.containsKey(GameFacts.id(in.getItem()))) return false;
        return true;
    }

    /** What the carried boxes of this run hold, by item id. */
    static Map<String, Integer> boxed(GatherRun run, LocalPlayer p) {
        Map<String, Integer> out = new HashMap<>();
        if (!on) return out;
        for (int i = 0; i < 36; i++) {
            ItemStack s = p.getInventory().getItem(i);
            if (!ours(run, s)) continue;
            for (ItemStack in : inside(s)) out.merge(GameFacts.id(in.getItem()), in.getCount(), Integer::sum);
        }
        return out;
    }

    /** Stacks (chest slots) the carried boxes hold. */
    static int stacks(GatherRun run, LocalPlayer p) {
        int n = 0;
        if (on) for (int i = 0; i < 36; i++) { ItemStack s = p.getInventory().getItem(i); if (ours(run, s)) n += inside(s).size(); }
        return n;
    }

    /** How many of {@code give} go into {@code box}. */
    static int fits(ItemStack box, Map<Item, Integer> give) {
        List<ItemStack> in = inside(box);
        int free = SLOTS - in.size(), total = 0;
        for (var e : give.entrySet()) {
            int max = e.getKey().getDefaultMaxStackSize(), top = 0;
            for (ItemStack s : in) if (s.is(e.getKey())) top += Math.max(0, max - s.getCount());
            int rest = Math.max(0, e.getValue() - top), slots = Math.min(free, (rest + max - 1) / max);
            free -= slots;
            total += Math.min(e.getValue(), top + slots * max);
        }
        return total;
    }

    /** The build's items among {@code give}. */
    static Map<Item, Integer> goalOnly(GatherRun run, Map<Item, Integer> give) {
        Map<Item, Integer> out = new LinkedHashMap<>();
        for (var e : give.entrySet()) if (run.goal.containsKey(GameFacts.id(e.getKey()))) out.put(e.getKey(), e.getValue());
        return out;
    }

    /** The carried box to fill now: room for a stack of {@code give} (the build's items), the fullest such; else null. */
    static ItemStack toFill(GatherRun run, LocalPlayer p, Map<Item, Integer> give) {
        if (!on) return null;
        ItemStack best = null;
        for (int i = 0; i < 36; i++) {
            ItemStack s = p.getInventory().getItem(i);
            if (!ours(run, s) || fits(s, give) < 64) continue;
            if (best == null || inside(s).size() > inside(best).size()) best = s;
        }
        return best == null ? null : best.copy();
    }

    /** A carried box of this run with something in it, or null. */
    static ItemStack loaded(GatherRun run, LocalPlayer p) {
        if (on) for (int i = 0; i < 36; i++) { ItemStack s = p.getInventory().getItem(i); if (ours(run, s) && !inside(s).isEmpty()) return s.copy(); }
        return null;
    }

    /** A box item holding exactly {@code left} and nothing else; an empty {@code left} tells no box from another. */
    static boolean holds(ItemStack box, Map<Item, Integer> left) {
        if (!isBox(box) || left.isEmpty()) return false;
        Map<Item, Integer> in = new HashMap<>();
        for (ItemStack s : inside(box)) {
            if (!mcbc.SupplyStock.plain(s)) return false;
            in.merge(s.getItem(), s.getCount(), Integer::sum);
        }
        return in.equals(left);
    }

    static int boxesCarried(LocalPlayer p) {
        int n = 0;
        for (int i = 0; i < 36; i++) if (isBox(p.getInventory().getItem(i))) n++;
        return n;
    }

    enum Task { FILL, UNLOAD, TAKE_BACK }

    /** The box standing in the world (or lying there, just broken): where, and how many boxes are carried once it is back. */
    static final class Out {
        final BlockPos pos;
        int want;
        /** Its entry in the storage and the ledger while it stands with something known to be in it, else null. */
        Storage.Box box;
        /** What it holds as the bot set it down or left it: what tells it apart from another box. */
        final Map<Item, Integer> left = new HashMap<>();

        Out(BlockPos pos, int want) { this.pos = pos.immutable(); this.want = want; }
    }

    /** One box: set down, filled or emptied, broken, picked up. */
    static final class Job extends GatherRun.Action {
        final Bulk bulk;
        final GatherRun run;
        final Task task;
        /** The carried box to set down (null for {@link Task#TAKE_BACK}). */
        final ItemStack chosen;
        String sub;
        private Object visit;
        final Map<Item, Integer> load = new LinkedHashMap<>();
        int walkT, holdWait, holdMiss, placeT, breakT, pickT, tries, noSpot, roams, moved, walkLimit;
        boolean counted;
        BlockPos spot;
        String failed;

        Job(Bulk bulk, Task task, ItemStack chosen) {
            this.bulk = bulk;
            this.run = bulk.run;
            this.task = task;
            this.chosen = chosen;
            this.sub = task == Task.UNLOAD ? "walk" : task == Task.FILL ? "place" : "back";
            if (task == Task.TAKE_BACK) spot = bulk.out.pos;
        }

        @Override String tick(Minecraft mc) {
            t++;
            LocalPlayer p = mc.player;
            switch (sub) {
                case "walk" -> {
                    if (p.blockPosition().distSqr(run.home) <= 9) { GatherWalk.cancel(); sub = "place"; return null; }
                    if (walkT++ == 0 || (!GatherWalk.walking() && walkT % 40 == 0)) GatherWalk.walkNear(run.home, 2);
                    if (walkT > 20 * 240) return "could not walk to the build site with a shulker box";
                    return null;
                }
                case "place" -> {
                    spot = run.placeSpot(mc, false, c -> opensAt(mc, c));
                    if (spot == null) {
                        if (++noSpot % 60 != 0) return null;
                        // no cell for it from here: from a few blocks to another side
                        if (++roams > 4) return giveUp(mc, "no room to set a shulker box down");
                        Direction d = Direction.from2DDataValue(roams - 1);
                        BlockPos from = task == Task.UNLOAD ? run.home : p.blockPosition();
                        GatherWalk.walkNear(from.relative(d, 5), 1);
                        return null;
                    }
                    // (a screen left open keeps the hand from changing)
                    if (p.containerMenu != p.inventoryMenu) { p.closeContainer(); return null; }
                    if (!GatherRun.hold(mc, s -> ItemStack.isSameItemSameComponents(s, chosen))) return ++holdMiss < 40 ? null : giveUp(mc, "the shulker box to set down is not at hand");
                    if (holdWait++ < 2) { if (holdWait == 1) GatherWalk.cancel(); return null; }
                    holdWait = 0;
                    bulk.out = new Out(spot, boxesCarried(p));
                    for (ItemStack in : inside(chosen)) bulk.out.left.merge(in.getItem(), in.getCount(), Integer::sum);
                    BaseGuard.ownBox = spot.immutable();
                    GatherRun.useOn(mc, spot.below(), Direction.UP);
                    sub = "placed";
                    placeT = 0;
                    return null;
                }
                case "placed" -> {
                    if (mc.level.getBlockState(spot).getBlock() instanceof ShulkerBoxBlock) {
                        register();
                        sub = "open";
                        return null;
                    }
                    if (++placeT > 20) {
                        run.badSpots.add(spot);
                        bulk.out = null;
                        BaseGuard.ownBox = null;
                        sub = "place";
                        if (++tries > 6) return giveUp(mc, "could not set a shulker box down");
                    }
                    return null;
                }
                case "back" -> {
                    if (walkLimit == 0) walkLimit = 20 * (120 + (int) Math.sqrt(spot.distSqr(p.blockPosition())));
                    if (!mc.level.hasChunkAt(spot) || !GatherRun.inReach(p, spot)) {
                        if (walkT == 0 || (!GatherWalk.walking() && walkT % 40 == 0)) GatherWalk.walkNear(spot, 2);
                        if (++walkT > walkLimit) return giveUp(mc, "can't get back to the shulker box at " + spot.toShortString());
                        return null;
                    }
                    GatherWalk.cancel();
                    if (mc.level.getBlockState(spot).getBlock() instanceof ShulkerBoxBlock) {
                        bulk.out.want = boxesCarried(p) + 1;   // (counted now: other boxes may have gone since)
                        if (bulk.out.box == null) register();
                        bulk.out.box.skipped = null;
                        sub = "prove";
                    } else if (Storage.kind(mc.level.getBlockState(spot)) != null) {
                        run.note("  the shulker box at " + spot.toShortString() + " is gone: another container stands there, which is left alone");
                        lose(false);
                        return GatherRun.OK;
                    } else {   // (broken before it was interrupted, or gone: if it lies there it is picked up; it no longer stands)
                        if (bulk.out.box != null) bulk.out.box.skipped = LYING;
                        sub = "pick";
                    }
                    return null;
                }
                case "prove" -> {   // (a box is broken only once it has shown what the bot left in it)
                    if (visit == null) visit = run.visit(bulk.out.box);
                    String r = run.visitTick(visit, mc);
                    if (r == null) return null;
                    visit = null;
                    if (p.containerMenu != p.inventoryMenu) p.closeContainer();
                    GatherWalk.cancel();
                    if (r.startsWith(Bulk.DOUBT)) return leaveStanding();
                    if (!r.equals(GatherRun.OK)) return giveUp(mc, "the shulker box at " + spot.toShortString() + " cannot be looked into: " + r);
                    bulk.unproven.remove(spot);
                    BaseGuard.ownBox = spot.immutable();
                    sub = "break";
                    return null;
                }
                case "open" -> {
                    if (visit == null) visit = run.visit(bulk.out.box);
                    String r = run.visitTick(visit, mc);
                    if (r == null) return null;
                    visit = null;
                    if (r.startsWith(Bulk.DOUBT)) {
                        if (p.containerMenu != p.inventoryMenu) p.closeContainer();
                        return leaveStanding();
                    }
                    if (!r.equals(GatherRun.OK)) {
                        failed = "the shulker box at " + spot.toShortString() + ": " + r;
                        if (p.containerMenu != p.inventoryMenu) p.closeContainer();
                        sub = "break";
                        return null;
                    }
                    AbstractContainerMenu m = p.containerMenu;
                    int n = Chests.boxSlots(m);
                    if (task == Task.FILL) {
                        for (var e : goalOnly(run, bulk.depositable(p)).entrySet()) moved += Chests.move(mc, m, n, m.slots.size(), 0, n, e.getKey(), e.getValue());
                        if (moved == 0) failed = "nothing went into the shulker box at " + spot.toShortString();
                        sub = "break";
                    } else {
                        for (var e : Chests.contents(m).entrySet()) {
                            int max = e.getKey().getDefaultMaxStackSize(), free = Chests.freeSlots(p);
                            // (one slot stays free: a container opens only with a free or safe hand)
                            int k = Math.min(e.getValue(), Chests.room(p, e.getKey()) - Math.min(free, 1) * max);
                            if (k <= 0) continue;
                            int got = Chests.move(mc, m, 0, n, n, m.slots.size(), e.getKey(), k);
                            if (got > 0) load.merge(e.getKey(), got, Integer::sum);
                        }
                        if (load.isEmpty() && !Chests.contents(m).isEmpty()) failed = "no room in the inventory to empty a shulker box";
                        sub = load.isEmpty() ? "break" : "chest";
                    }
                    bulk.out.box.items.clear();
                    bulk.out.box.items.putAll(Chests.contents(m));
                    p.closeContainer();
                    GatherWalk.cancel();
                    bulk.sync();
                    return null;
                }
                case "chest" -> {
                    Storage.Box d = bulk.boxNear(p, true);
                    if (d == null) {
                        run.note("  the site's chests are full; keeping " + load);
                        failed = "the site's chests are full";
                        sub = "break";
                        return null;
                    }
                    if (visit == null) visit = run.visit(d);
                    String r = run.visitTick(visit, mc);
                    if (r == null) return null;
                    visit = null;
                    if (!r.equals(GatherRun.OK)) {
                        run.note("  the site's " + d.where() + ": " + r);
                        if (p.containerMenu != p.inventoryMenu) p.closeContainer();
                        if (r.equals(GatherRun.NO_HAND)) { failed = r; sub = "break"; }
                        else d.skipped = r;
                        return null;
                    }
                    AbstractContainerMenu m = p.containerMenu;
                    int n = Chests.boxSlots(m);
                    for (var e : new LinkedHashMap<>(load).entrySet()) {
                        int put = Chests.move(mc, m, n, m.slots.size(), 0, n, e.getKey(), e.getValue());
                        moved += put;
                        if (put > 0) run.left.merge(GameFacts.id(e.getKey()), put, Integer::sum);
                        if (put >= e.getValue()) load.remove(e.getKey());
                        else { load.put(e.getKey(), e.getValue() - put); bulk.fullBoxes.add(d.pos); }
                    }
                    d.items.clear();
                    d.items.putAll(Chests.contents(m));
                    d.atMs = System.currentTimeMillis();
                    p.closeContainer();
                    GatherWalk.cancel();
                    bulk.sync();
                    if (load.isEmpty()) sub = bulk.out.box.items.isEmpty() ? "break" : "open";
                    return null;
                }
                case "break" -> {
                    if (!(mc.level.getBlockState(spot).getBlock() instanceof ShulkerBoxBlock)) {
                        mc.options.keyAttack.setDown(false);
                        AimFree.digTarget = null;
                        // (broken: the ledger keeps it until it is in the inventory again)
                        if (bulk.out.box != null) {
                            bulk.out.left.clear();
                            bulk.out.left.putAll(bulk.out.box.items);
                            bulk.out.box.skipped = LYING;
                            bulk.sync();
                        }
                        sub = "pick";
                        return null;
                    }
                    if (!GatherRun.inReach(p, spot)) {
                        // (knocked away mid-break: the attack is let go, or it would break whatever is looked at; once back the box is asked again)
                        mc.options.keyAttack.setDown(false);
                        AimFree.digTarget = null;
                        sub = "back";
                        walkT = 0;
                        return null;
                    }
                    // (a box broken with no slot free would lie there: it stays up and is come back for)
                    if (!mc.options.keyAttack.isDown() && Chests.freeSlots(p) == 0) return GatherRun.OK;
                    if (++breakT > 20 * 60) return giveUp(mc, "could not break the shulker box at " + spot.toShortString());
                    if (breakT % 100 == 1) GatherWalk.cancel();
                    GatherRun.holdBestTool(mc, mc.level.getBlockState(spot));
                    AimFree.digTarget = spot;
                    Direction face = GatherRun.facing(p, spot);
                    GatherRun.lookAt(p, Vec3.atCenterOf(spot).add(face.getStepX() * 0.5, face.getStepY() * 0.5, face.getStepZ() * 0.5));
                    mc.options.keyAttack.setDown(true);
                    return null;
                }
                case "pick" -> {
                    if (boxesCarried(p) >= bulk.out.want) {
                        GatherWalk.cancel();
                        if (bulk.out.box != null) bulk.forget(bulk.out.box);
                        bulk.unproven.remove(spot);
                        bulk.out = null;
                        BaseGuard.ownBox = null;
                        if (task == Task.FILL) {
                            if (moved > 0) { bulk.boxFills++; run.note("  put " + moved + " items into a carried shulker box (" + stacks(run, p) + " stacks in the boxes now)"); }
                        } else if (task == Task.UNLOAD) run.note("  emptied a shulker box into the site's chests (" + moved + " items; " + stacks(run, p) + " stacks still boxed)");
                        else run.note("  took the shulker box back");
                        return failed != null ? giveUp(mc, failed) : GatherRun.OK;
                    }
                    if (++pickT > 20 * 30) {
                        run.note("  a shulker box was lost: broken at " + spot.toShortString() + " and not picked up");
                        fail();
                        // (a run after this one looks once more; one that has looked takes it off the ledger)
                        lose(bulk.unproven.contains(spot));
                        return GatherRun.OK;   // (what it held no longer counts: the plan gets it again)
                    }
                    if (pickT % 20 == 10) {
                        List<ItemEntity> seen = mc.level.getEntitiesOfClass(ItemEntity.class, new AABB(spot).inflate(8), e -> holds(e.getItem(), bulk.out.left));
                        // (from a run before, only a box holding what it held is gone for: any other lying there is not the bot's)
                        if (!seen.isEmpty()) GatherWalk.walkTo(seen.get(0).blockPosition());
                        else if (!bulk.unproven.contains(spot)) GatherWalk.walkTo(spot);
                    }
                    return null;
                }
                default -> { return GatherRun.OK; }
            }
        }

        /** The box that now stands at {@code spot} goes into the storage and the ledger, with what it held when set down. */
        private void register() {
            Storage.Box b = new Storage.Box(spot, null, "shulker_box");
            b.cache = true;
            b.read = true;
            b.items.putAll(bulk.out.left);
            run.storage.boxes.add(b);
            bulk.out.box = b;
            bulk.sync();
        }

        /** The box at {@code spot} is not to be had: out of the storage, and ({@code offLedger}) off the ledger. */
        private void lose(boolean offLedger) {
            if (bulk.out.box != null) {
                if (offLedger) bulk.forget(bulk.out.box);
                else run.storage.boxes.remove(bulk.out.box);
            }
            bulk.unproven.remove(spot);
            bulk.abandonBox();
        }

        /** The box standing there is not proven the bot's ({@link Bulk#doubt} has said why): it stays. */
        private String leaveStanding() {
            fail();
            bulk.abandonBox();
            return GatherRun.OK;
        }

        private void fail() {
            if (!counted) { counted = true; bulk.boxFails++; }
        }

        /**
         * A box job that could not be done. While the box stands it is broken and taken back first; one that can't be
         * had is left as an ordinary cache. A failed fill is not the run's end (the chest caches carry on); at the site
         * the reason is the step's.
         */
        private String giveUp(Minecraft mc, String why) {
            run.note("  " + why);
            fail();
            mc.options.keyAttack.setDown(false);
            AimFree.digTarget = null;
            if (mc.player.containerMenu != mc.player.inventoryMenu) mc.player.closeContainer();
            if (bulk.out != null && bulk.out.box != null && !sub.equals("break") && !sub.equals("back") && !sub.equals("prove")) { failed = why; sub = "break"; return null; }
            if (bulk.out != null) bulk.abandonBox();
            return task == Task.UNLOAD ? why : GatherRun.OK;
        }

        @Override void stop(Minecraft mc) {
            GatherWalk.cancel();
            mc.options.keyAttack.setDown(false);
            AimFree.digTarget = null;
            if (mc.player != null && mc.player.containerMenu != mc.player.inventoryMenu) mc.player.closeContainer();
        }

        /** Scaffolding only once 45 s of walking have not got it there. */
        @Override boolean placeOk() { return sub.equals("place") || sub.equals("placed") || walkT > 20 * 45; }

        @Override public String toString() {
            return task == Task.FILL ? "filling a shulker box" : task == Task.UNLOAD ? "emptying a shulker box at the build site" : "taking a shulker box back";
        }
    }

    /** A cell a box set down on the floor can open in and be taken back from: nothing over its lid, no fluid about. */
    static boolean opensAt(Minecraft mc, BlockPos c) {
        BlockPos up = c.above();
        if (!mc.level.getBlockState(up).getCollisionShape(mc.level, up).isEmpty()) return false;
        // (a click on a chest or a crafting table opens it instead of putting the box on it)
        var under = mc.level.getBlockState(c.below());
        if (under.hasBlockEntity() || under.getMenuProvider(mc.level, c.below()) != null) return false;
        for (BlockPos q : new BlockPos[] {up, c.below().north(), c.below().south(), c.below().east(), c.below().west(), c.north(), c.south(), c.east(), c.west()})
            if (!mc.level.getFluidState(q).isEmpty()) return false;
        return true;
    }

    /** Takes a box that is in the inventory again off the run's storage and the ledger. */
    static void forget(Bulk bulk, Storage.Box box) {
        bulk.run.storage.boxes.remove(box);
        bulk.unproven.remove(box.pos);
        String id = Ledger.id(bulk.dim, box.pos.getX(), box.pos.getY(), box.pos.getZ());
        try { bulk.book.remove(bulk.ledger, id); } catch (RuntimeException e) { bulk.run.note("  ledger not written: " + e); }
    }
}
