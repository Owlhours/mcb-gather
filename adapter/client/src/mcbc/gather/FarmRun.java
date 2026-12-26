package mcbc.gather;

import net.minecraft.world.inventory.ContainerInput;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import mcb.gather.CaneHarvest;
import mcb.gather.Cell;
import mcb.gather.Farm;
import mcbc.McbcMod;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.animal.sheep.Sheep;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/**
 * One harvest of a named farm ({@code /mcbc farm harvest}). A sheep pen: walk to each grown sheep in the box that has its wool, shear it with
 * the shears of the hotbar (never hit it), pick the wool up; the bot has to be inside the pen (no gate is opened yet). A sugar cane farm: walk there with the own walker ({@link OwnWalk}, which here
 * neither digs nor places), break every cane that stands on a cane ({@link CaneHarvest}), pick up the drops, say how many came in
 * and stop. While it runs the guard refuses every other break and every placement, anywhere.
 *
 * <p>No key is ever pressed for it: a cane breaks at one call of the game mode (it has no hardness), and the walking goes through
 * {@link mcbc.BotInput}. The player's keys, K, /mcbc pause, resume and stop work as for a gathering run. Game thread.</p>
 */
public final class FarmRun {
    /** Ticks between two breaks. */
    private static final int BREAK_GAP = 4;
    /** Ticks with nothing left to break or pick up before it is over: what was broken last drops, and falls. */
    private static final int SETTLE = 40;
    /** The same while a drop is still in the air (nothing to walk to yet). */
    private static final int SETTLE_LOOSE = 200;
    /** Ticks on one walk goal without coming 4 blocks nearer before it is given up. */
    private static final int GOAL_LIMIT = 20 * 30;
    /** Breaks of one cell (the server keeps putting it back) before it is left. */
    private static final int BREAKS = 3;
    /** Ticks after a shearing: the server has to say the wool is off. */
    private static final int SHEAR_GAP = 10;

    static FarmRun current;

    final Farm farm;
    private final Object world;
    private final OwnerKeys ownerKeys = new OwnerKeys();
    private BaseGuard guard;
    private boolean paused;
    private final int before;
    private int t, cool, quiet, waited;
    /** How long a tree harvest waits for saplings from the decaying leaves (ticks; under NO_PROGRESS). */
    private static final int SAPLING_WAIT = 20 * 150;
    private static final int NO_PROGRESS = 3600;
    private int lastGot, gotAt;

    /** What it walks to: a cane (Cell), a drop (ItemEntity) or a column not loaded yet ({@link #FAR}). */
    Object goal;
    BlockPos goalAt;
    private int goalT, walks, idleT;
    private double goalBest;
    /** Canes and drops given up in a row, with nothing broken in between: at three the farm is out of reach. */
    private int fails;
    private static final Object FAR = new Object();
    private final Map<Cell, Integer> broken = new HashMap<>();
    /** Canes it could not get to (or could not break), and drops it could not pick up (entity ids). */
    private final Set<Cell> skipped = new HashSet<>();
    private final Set<Integer> left = new HashSet<>();
    /** Clicks on each sheep (entity id). */
    private final Map<Integer, Integer> clicks = new HashMap<>();
    /** Sheep whose wool came off at a click of this harvest. */
    private final Set<Integer> shorn = new HashSet<>();

    private FarmRun(Minecraft mc, Farm farm) {
        this.farm = farm;
        this.world = mc.level;
        this.before = carried(mc.player);
    }

    private boolean sheep() { return Farm.SHEEP.equals(farm.kind()); }

    private boolean trees() { return Farm.TREES.equals(farm.kind()); }

    // ---- a tree farm: fell every trunk of the box, pick up, plant a sapling where a trunk stood
    /** Where a trunk stood on the ground at the start, and the sapling that goes there; null until looked. */
    private Map<BlockPos, net.minecraft.world.item.Item> stumps;
    private BlockPos chopping;
    private boolean wasLeaf;
    private int chopT, felled, planted;
    private final Set<BlockPos> unreached = new HashSet<>();

    /** A log is being broken (Driver.holdBreak). */
    public static boolean chopping() { return current != null && !current.paused && current.chopping != null; }

    /** (a short oak's leaves begin at head height: no way in to what fell there. Once a drop was given up, those are cut, and it is tried again) */
    private boolean low, cleared;
    private boolean wood(Minecraft mc, BlockPos q) { return log(mc, q) || low && q.getY() == farm.y0() + 1 && mc.level.getBlockState(q).is(net.minecraft.tags.BlockTags.LEAVES); }

    private static boolean log(Minecraft mc, BlockPos q) { return mc.level.getBlockState(q).is(net.minecraft.tags.BlockTags.LOGS); }

    private static int slotOf(LocalPlayer p, net.minecraft.world.item.Item item) {
        for (int i = 0; i < 36; i++) if (p.getInventory().getItem(i).is(item)) return i;
        return -1;
    }

    /** The ground level under a log's column: where one stands to cut it (on uneven ground not the bot's own level). */
    private static BlockPos foot(Minecraft mc, BlockPos q) {
        BlockPos at = q;
        for (int i = 0; i < 16; i++) {
            var s = mc.level.getBlockState(at.below());
            if (!s.isAir() && !s.is(net.minecraft.tags.BlockTags.LOGS) && !s.is(net.minecraft.tags.BlockTags.LEAVES) && !s.getCollisionShape(mc.level, at.below()).isEmpty()) break;
            at = at.below();
        }
        return at;
    }

    private void fell(Minecraft mc) {
        LocalPlayer p = mc.player;
        if (stumps == null) {
            stumps = new java.util.LinkedHashMap<>();
            for (int y = farm.y0(); y <= farm.y1(); y++) for (int z = farm.z0(); z <= farm.z1(); z++) for (int x = farm.x0(); x <= farm.x1(); x++) {
                BlockPos q = new BlockPos(x, y, z);
                if (!log(mc, q) || log(mc, q.below())) continue;
                String id = GameFacts.id(mc.level.getBlockState(q).getBlock().asItem());
                var sapling = net.minecraft.core.registries.BuiltInRegistries.ITEM.getOptional(net.minecraft.resources.Identifier.tryParse(id.replace("_log", "_sapling"))).orElse(null);
                // (a trunk's foot: its sapling could stand there)
                if (sapling != null && net.minecraft.world.level.block.Block.byItem(sapling).defaultBlockState().canSurvive(mc.level, q)) stumps.put(q, sapling);
            }
        }
        Vec3 eye = p.getEyePosition();
        if (chopping != null) {
            BlockHitResult hit = AimFree.hitOn(mc, chopping, eye);
            if (wood(mc, chopping) && hit != null && ++chopT < 200) {
                GatherRun.lookAt(p, hit.getLocation());
                mc.gameMode.continueDestroyBlock(chopping, hit.getDirection());
                p.swing(InteractionHand.MAIN_HAND);
                return;
            }
            if (!wood(mc, chopping)) { if (!wasLeaf) felled++; fails = 0; }
            else { mc.gameMode.stopDestroyBlock(); if (chopT >= 200) unreached.add(chopping); }
            chopping = null;
            cool = 4;
            return;
        }
        List<BlockPos> logs = new ArrayList<>();
        for (int y = farm.y0(); y <= farm.y1(); y++) for (int z = farm.z0(); z <= farm.z1(); z++) for (int x = farm.x0(); x <= farm.x1(); x++) {
            BlockPos q = new BlockPos(x, y, z);
            if (log(mc, q) && !unreached.contains(q)) logs.add(q);
        }
        low = logs.isEmpty() && !left.isEmpty() && !cleared;
        if (low) {
            int y = farm.y0() + 1;
            for (int z = farm.z0(); z <= farm.z1(); z++) for (int x = farm.x0(); x <= farm.x1(); x++) { BlockPos q = new BlockPos(x, y, z); if (wood(mc, q) && !unreached.contains(q)) logs.add(q); }
            if (logs.isEmpty()) { cleared = true; low = false; left.clear(); }
        }
        // the lowest log in reach, then the nearest
        BlockPos in = null;
        for (BlockPos q : logs)
            if (AimFree.hitOn(mc, q, eye) != null && (in == null || q.getY() < in.getY() || q.getY() == in.getY() && q.distSqr(p.blockPosition()) < in.distSqr(p.blockPosition()))) in = q;
        if (in != null) {
            quiet = 0;
            if (goal != null) { OwnWalk.cancel(); goal = null; }
            if (cool > 0) return;
            BlockHitResult hit = AimFree.hitOn(mc, in, eye);
            GatherRun.lookAt(p, hit.getLocation());
            chopping = in;
            wasLeaf = !log(mc, in);
            chopT = 0;
            mc.gameMode.startDestroyBlock(in, hit.getDirection());
            p.swing(InteractionHand.MAIN_HAND);
            return;
        }
        // drops, then the next trunk, then the planting
        ItemEntity drop = null;
        for (ItemEntity e : cane(mc))
            if (!left.contains(e.getId()) && (e.onGround() || e.isInWater()) && e.getY() < p.getY() + 1.2 && (drop == null || e.distanceToSqr(p) < drop.distanceToSqr(p))) drop = e;
        if (goal instanceof ItemEntity g && cane(mc).contains(g) && g.getY() < p.getY() + 1.2) drop = g;
        if (drop != null && (logs.isEmpty() || drop.distanceToSqr(p) < 6 * 6)) {
            quiet = 0;
            if (!walk(drop, drop.blockPosition(), -1)) { left.add(drop.getId()); goal = null; OwnWalk.cancel(); }
            return;
        }
        if (!logs.isEmpty()) {
            quiet = 0;
            BlockPos next = null;
            for (BlockPos q : logs) if (next == null || q.getY() < next.getY() || q.getY() == next.getY() && q.distSqr(p.blockPosition()) < next.distSqr(p.blockPosition())) next = q;
            if (goal instanceof BlockPos g && logs.contains(g)) next = g;
            if (!walk(next, foot(mc, next), 2)) {
                // out of reach: that log and what stands over it are left, the other trunks are still felled (no "three fails" for a tall one)
                for (BlockPos q : logs) if (q.getX() == next.getX() && q.getZ() == next.getZ() && q.getY() >= next.getY()) unreached.add(q);
                OwnWalk.cancel();
                goal = null;
            }
            return;
        }
        for (var e : stumps.entrySet()) {
            BlockPos at = e.getKey();
            if (unreached.contains(at) || !mc.level.getBlockState(at).canBeReplaced() || slotOf(p, e.getValue()) < 0) continue;
            quiet = 0;
            // (not from inside the cell it goes into)
            if (p.getBoundingBox().intersects(new net.minecraft.world.phys.AABB(at))) { walk("aside", at.offset(2, 0, 0), -1); return; }
            // (the ground's sides are buried: the click goes on its top face, which needs reach only)
            Vec3 top = new Vec3(at.getX() + 0.5, at.getY(), at.getZ() + 0.5);
            if (eye.distanceTo(top) > p.blockInteractionRange() - 0.3) { if (!walk(at, at, 2)) { unreached.add(at); giveUp(mc); } return; }
            if (goal != null) { OwnWalk.cancel(); goal = null; }
            if (cool > 0) return;
            int slot = slotOf(p, e.getValue());
            if (slot >= 9) { mc.gameMode.handleContainerInput(p.inventoryMenu.containerId, slot, 8, ContainerInput.SWAP, p); cool = 4; return; }
            if (p.getInventory().getSelectedSlot() != slot) { p.getInventory().setSelectedSlot(slot); cool = 2; return; }
            GatherRun.lookAt(p, top);
            mc.gameMode.useItemOn(p, InteractionHand.MAIN_HAND, new BlockHitResult(top, net.minecraft.core.Direction.UP, at.below(), false));
            p.swing(InteractionHand.MAIN_HAND);
            if (!mc.level.getBlockState(at).canBeReplaced()) planted++;
            else if (broken.merge(new Cell(at.getX(), at.getY(), at.getZ()), 1, Integer::sum) > BREAKS) unreached.add(at);
            cool = 10;
            return;
        }
        if (goal != null) { OwnWalk.cancel(); goal = null; }
        // a farm built from nothing has no spare sapling: they drop as the leaves decay, minutes after the last log
        if (felled > 0 && waited < SAPLING_WAIT && stumps.entrySet().stream().anyMatch(e -> !unreached.contains(e.getKey())
                && mc.level.getBlockState(e.getKey()).canBeReplaced() && slotOf(p, e.getValue()) < 0)) {
            if (waited++ == 0) say("farm " + farm.name() + ": no sapling to plant yet, waiting for the leaves to drop one");
            if (waited % 200 == 0) left.clear();   // (what lay on the leaves and was given up may lie on the ground now)
            return;
        }
        if (++quiet < SETTLE_LOOSE) return;
        long bare = stumps.keySet().stream().filter(q -> mc.level.getBlockState(q).canBeReplaced()).count();
        if (bare > 0 || !unreached.isEmpty()) say("farm " + farm.name() + ": " + bare + " spots not replanted, " + unreached.size() + " places not reached");
        end(mc, "farm " + farm.name() + ": harvested " + gained(mc) + " logs (" + felled + " felled), replanted " + planted + " of " + stumps.size());
    }

    private boolean cobble() { return Farm.COBBLE.equals(farm.kind()); }

    // ---- a cobblestone generator: break what forms in the box, until a stack is in
    private static final int STACK = 64;
    private int dry, mined, approach;

    static boolean formed(Minecraft mc, BlockPos q) {
        var s = mc.level.getBlockState(q);
        return s.is(Blocks.COBBLESTONE) || s.is(Blocks.STONE);
    }

    /** The nearest cell beside the forming block to stand in: a floor under it, room for the player, no fluid; null where none. */
    private BlockPos standBy(Minecraft mc, BlockPos at) {
        BlockPos best = null, feet = mc.player.blockPosition();
        for (var d : net.minecraft.core.Direction.Plane.HORIZONTAL) {
            BlockPos q = at.relative(d);
            if (mc.level.getBlockState(q.below()).getCollisionShape(mc.level, q.below()).isEmpty()) continue;
            boolean room = true;
            for (BlockPos c : new BlockPos[] {q, q.above()}) {
                var s = mc.level.getBlockState(c);
                room &= s.getFluidState().isEmpty() && (s.getCollisionShape(mc.level, c).isEmpty() || s.getBlock() instanceof net.minecraft.world.level.block.FenceGateBlock);
            }
            if (room && (best == null || q.distSqr(feet) < best.distSqr(feet))) best = q;
        }
        return best;
    }

    private void mine(Minecraft mc) {
        LocalPlayer p = mc.player;
        int pick = -1;
        for (int i = 0; i < 9; i++) if (p.getInventory().getItem(i).is(net.minecraft.tags.ItemTags.PICKAXES)) { pick = i; break; }
        if (pick < 0) { stop(mc, "no pickaxe in the hotbar (by hand a block drops nothing)"); return; }
        if (chopping != null) {
            BlockHitResult hit = AimFree.hitOn(mc, chopping, p.getEyePosition());
            if (formed(mc, chopping) && hit != null && ++chopT < 200) {
                GatherRun.lookAt(p, hit.getLocation());
                mc.gameMode.continueDestroyBlock(chopping, hit.getDirection());
                p.swing(InteractionHand.MAIN_HAND);
                return;
            }
            if (!formed(mc, chopping)) mined++; else mc.gameMode.stopDestroyBlock();
            chopping = null;
            cool = 6;
            return;
        }
        if (gained(mc) >= STACK) { end(mc, "farm " + farm.name() + ": harvested " + gained(mc) + " cobblestone (" + mined + " blocks broken)"); return; }
        if (p.getInventory().getSelectedSlot() != pick) { p.getInventory().setSelectedSlot(pick); cool = 2; return; }
        if (cool > 0) return;
        // first right up to it (what pops off then reaches the bot); where that can't be done, from wherever it is in reach
        BlockPos mid = new BlockPos((farm.x0() + farm.x1()) / 2, farm.y0(), (farm.z0() + farm.z1()) / 2);
        if (approach >= 0 && approach++ < 400) {
            BlockPos stand = standBy(mc, mid);
            if (stand != null && !p.blockPosition().equals(stand)) { if (!OwnWalk.walking() && approach % 20 == 1) start(stand, -1); return; }
            approach = -1;
            OwnWalk.cancel();
        }
        for (int y = farm.y0(); y <= farm.y1(); y++) for (int z = farm.z0(); z <= farm.z1(); z++) for (int x = farm.x0(); x <= farm.x1(); x++) {
            BlockPos q = new BlockPos(x, y, z);
            if (!formed(mc, q)) continue;
            BlockHitResult hit = AimFree.hitOn(mc, q, p.getEyePosition());
            if (hit == null) continue;
            dry = 0;
            if (goal != null) { OwnWalk.cancel(); goal = null; }
            GatherRun.lookAt(p, hit.getLocation());
            chopping = q;
            chopT = 0;
            mc.gameMode.startDestroyBlock(q, hit.getDirection());
            p.swing(InteractionHand.MAIN_HAND);
            return;
        }
        // nothing in reach: walk to it once, then wait for the next block
        if (++dry > 200) { end(mc, "farm " + farm.name() + ": harvested " + gained(mc) + " cobblestone (" + mined + " blocks broken); nothing more formed in reach"); return; }
        if (p.blockPosition().distSqr(mid) > 2 && !OwnWalk.walking() && dry % 20 == 1) start(mid, 1);
    }

    private boolean chest() { return Farm.CHEST.equals(farm.kind()); }

    // ---- an automatic farm: empty its containers
    /** The containers still to empty; null until the box is loaded and looked through. */
    private List<BlockPos> boxes;
    private int boxCount, unopened;
    /** The one clicked (or open) now. */
    private BlockPos opening;
    private int openT;
    private boolean full;
    private final Map<String, Integer> took = new java.util.TreeMap<>();

    /** The other half of a double chest, or null. */
    private static BlockPos otherHalf(Minecraft mc, BlockPos q) {
        var s = mc.level.getBlockState(q);
        if (!(s.getBlock() instanceof net.minecraft.world.level.block.ChestBlock)
            || s.getValue(net.minecraft.world.level.block.ChestBlock.TYPE) == net.minecraft.world.level.block.state.properties.ChestType.SINGLE) return null;
        return q.relative(net.minecraft.world.level.block.ChestBlock.getConnectedDirection(s));
    }

    private List<BlockPos> containers(Minecraft mc) {
        List<BlockPos> out = new ArrayList<>();
        for (int y = farm.y0(); y <= farm.y1(); y++) for (int z = farm.z0(); z <= farm.z1(); z++) for (int x = farm.x0(); x <= farm.x1(); x++) {
            BlockPos q = new BlockPos(x, y, z);
            var b = mc.level.getBlockState(q).getBlock();
            if (!(b instanceof net.minecraft.world.level.block.ChestBlock || b instanceof net.minecraft.world.level.block.BarrelBlock
                || b instanceof net.minecraft.world.level.block.ShulkerBoxBlock)) continue;
            BlockPos other = otherHalf(mc, q);
            if (other == null || !out.contains(other)) out.add(q);
        }
        return out;
    }

    private void closeBox(Minecraft mc) {
        if (opening != null && mc.player != null && mc.player.containerMenu != mc.player.inventoryMenu) mc.player.closeContainer();
        opening = null;
    }

    private void emptyBoxes(Minecraft mc) {
        LocalPlayer p = mc.player;
        if (boxes == null) {
            boxes = containers(mc);
            boxCount = boxes.size();
            if (boxes.isEmpty()) { end(mc, "farm " + farm.name() + ": no chest, barrel or shulker box in it"); return; }
        }
        if (opening != null) {
            openT++;
            var menu = p.containerMenu;
            if (menu == p.inventoryMenu || !Chests.isBoxMenu(menu)) {
                if (openT > 40) { unopened++; boxes.remove(opening); opening = null; }   // (it can't be opened: something on top of it)
                return;
            }
            if (openT < 8 || cool > 0) return;   // (the contents arrive after the screen)
            for (int i = 0; i < Chests.boxSlots(menu); i++) {
                ItemStack s = menu.getSlot(i).getItem();
                if (s.isEmpty()) continue;
                int had = s.getCount();
                String id = s.getItem().getDescriptionId().replaceAll(".*\\.", "");
                Chests.click(mc, menu, i, 0, ContainerInput.QUICK_MOVE);
                int moved = had - menu.getSlot(i).getItem().getCount();
                if (moved <= 0) { full = true; continue; }
                took.merge(id, moved, Integer::sum);
                cool = 2;
                return;
            }
            boxes.remove(opening);
            closeBox(mc);
            cool = 5;
            return;
        }
        if (boxes.isEmpty()) {
            String list = took.entrySet().stream().map(e -> e.getValue() + " " + e.getKey()).collect(java.util.stream.Collectors.joining(", "));
            if (unopened > 0) say("farm " + farm.name() + ": " + unopened + " containers could not be opened");
            if (full) say("farm " + farm.name() + ": the inventory is full, some was left in");
            end(mc, "farm " + farm.name() + ": took " + (list.isEmpty() ? "nothing" : list) + " from " + (boxCount - unopened) + " containers");
            return;
        }
        BlockPos next = null;
        for (BlockPos q : boxes) if (next == null || q.distSqr(p.blockPosition()) < next.distSqr(p.blockPosition())) next = q;
        if (goal instanceof BlockPos g && boxes.contains(g)) next = g;
        var hit = Chests.clickable(mc, next, otherHalf(mc, next));
        if (hit != null) {
            if (goal != null) { OwnWalk.cancel(); goal = null; }
            if (cool > 0) return;
            if (!Chests.safeHand(mc)) { stop(mc, "no way to free the hand to open a chest"); return; }
            Chests.use(mc, hit);
            opening = next;
            openT = 0;
            return;
        }
        // (no click from where "near it" ends, as from behind the chest next to it: then to each cell beside it in turn)
        if (goal != next) stand = 0;
        if (goal == next && !OwnWalk.walking() && goalT > 20) {
            List<BlockPos> sides = sides(mc, next);
            if (stand >= sides.size()) { unopened++; boxes.remove(next); goal = null; return; }
            start(sides.get(stand++), -1);
            goalT = 1;
            return;
        }
        if (goal != next) { walk(next, next, 2); return; }
        if (++goalT > GOAL_LIMIT) { unopened++; boxes.remove(next); goal = null; }
    }

    private int stand;

    /** The free cells beside a container (both halves of a double chest), nearest first. */
    private static List<BlockPos> sides(Minecraft mc, BlockPos box) {
        List<BlockPos> out = new ArrayList<>();
        BlockPos other = otherHalf(mc, box);
        for (BlockPos q : other == null ? new BlockPos[] {box} : new BlockPos[] {box, other})
            for (var d : net.minecraft.core.Direction.Plane.HORIZONTAL) {
                BlockPos s = q.relative(d);
                if (mc.level.getBlockState(s).getCollisionShape(mc.level, s).isEmpty()) out.add(s);
            }
        out.sort(java.util.Comparator.comparingDouble(q -> q.distSqr(mc.player.blockPosition())));
        return out;
    }

    /** What this farm gives. */
    private boolean output(ItemStack s) {
        if (trees()) return s.is(net.minecraft.tags.ItemTags.LOGS) || s.is(net.minecraft.tags.ItemTags.SAPLINGS) || s.is(Items.APPLE) || s.is(Items.STICK);
        if (cobble()) return s.is(Items.COBBLESTONE);
        return chest() ? !s.isEmpty() : sheep() ? s.is(net.minecraft.tags.ItemTags.WOOL) : s.is(Items.SUGAR_CANE);
    }

    private String what() { return cobble() ? "cobblestone" : trees() ? "logs" : chest() ? "items" : sheep() ? "wool" : "sugar_cane"; }

    /** The hotbar slot with shears, or -1. */
    private static int shears(LocalPlayer p) {
        for (int i = 0; i < 9; i++) if (p.getInventory().getItem(i).is(Items.SHEARS)) return i;
        return -1;
    }

    /** Brings shears from the backpack into the hotbar (an empty slot, else the last); false: none, or a container is open. */
    private static boolean takeShears(Minecraft mc) {
        LocalPlayer p = mc.player;
        if (shears(p) >= 0) return true;
        if (p.containerMenu != p.inventoryMenu) return false;
        var inv = p.getInventory();
        for (int i = 9; i < 36; i++) {
            if (!inv.getItem(i).is(Items.SHEARS)) continue;
            int to = 8;
            for (int h = 0; h < 9; h++) if (inv.getItem(h).isEmpty()) { to = h; break; }
            mc.gameMode.handleContainerInput(p.inventoryMenu.containerId, i, to, ContainerInput.SWAP, p);
            return shears(p) >= 0;
        }
        return false;
    }

    /** The grown sheep of the pen with their wool on, but for those given up. */
    private List<Sheep> woolly(Minecraft mc) {
        AABB box = new AABB(farm.x0(), farm.y0(), farm.z0(), farm.x1() + 1, farm.y1() + 1, farm.z1() + 1);
        List<Sheep> out = new ArrayList<>(mc.level.getEntitiesOfClass(Sheep.class, box));
        // (once a harvest: one that has its wool again before the others are done is for the next harvest)
        for (Sheep s : out) if (clicks.containsKey(s.getId()) && !s.readyForShearing()) { shorn.add(s.getId()); left.add(s.getId()); }
        out.removeIf(s -> !s.isAlive() || !s.readyForShearing() || left.contains(s.getId()));
        return out;
    }

    private void shear(Minecraft mc, Sheep s) {
        LocalPlayer p = mc.player;
        int slot = shears(p);
        if (slot < 0) {   // gone from the hotbar in mid-harvest: say what is where, fetch them again or stop
            StringBuilder where = new StringBuilder("menu " + p.containerMenu.containerId + ", cursor " + p.containerMenu.getCarried() + ":");
            for (int i = 0; i < p.getInventory().getContainerSize(); i++) if (!p.getInventory().getItem(i).isEmpty()) where.append(' ').append(i).append('=').append(p.getInventory().getItem(i));
            McbcMod.LOG.warn("[mcbc] farm: no shears in the hotbar; {}", where);
            if (!takeShears(mc)) stop(mc, "the shears are gone");
            cool = 5;
            return;
        }
        if (p.getInventory().getSelectedSlot() != slot) { p.getInventory().setSelectedSlot(slot); cool = 2; return; }
        // (a sheep that stays woolly after this many clicks is left)
        if (clicks.merge(s.getId(), 1, Integer::sum) > BREAKS) { left.add(s.getId()); return; }
        fails = 0;
        Vec3 at = s.getBoundingBox().getCenter();
        GatherRun.lookAt(p, at);
        mc.gameMode.interact(p, s, new EntityHitResult(s, at), InteractionHand.MAIN_HAND);
        p.swing(InteractionHand.MAIN_HAND);
        cool = SHEAR_GAP;
    }

    /** A harvest holds the player, running or paused. */
    public static boolean active() { return current != null; }

    /** A harvest is walking or breaking now. */
    static boolean driving() { return current != null && !current.paused; }

    public static boolean paused() { return current != null && current.paused; }

    /** Starts the harvest; why not, or null. */
    public static String start(Minecraft mc, Farm farm) {
        if (current != null) return "farm " + current.farm.name() + " is being harvested; /mcbc stop first";
        if (GatherRun.current != null) return "gathering is running; /mcbc stop first";
        if (NetherRun.running()) return "a nether run is going; /mcbc stop first";
        if (mc.player.isCreative() || mc.player.isSpectator()) return "switch to survival first";
        FarmRun r = new FarmRun(mc, farm);
        if (!r.chest() && r.room(mc.player) == 0) return "no room for " + r.what() + " in the inventory";
        if (r.sheep() && !takeShears(mc)) return "you need shears (none in your inventory)";
        current = r;
        if (mcbc.tactical.PlayerDrive.cancelMove()) McbcMod.event("farm " + farm.name() + ": cancelled the move order in progress");
        OwnWalk.resetPlaced();
        r.ownerKeys.remember(mc);
        r.guardUp(mc);
        r.say("farm " + farm.name() + ": harvesting. Press any movement key or Esc to pause; /mcbc stop ends it.");
        return null;
    }

    private void guardUp(Minecraft mc) {
        guard = new BaseGuard(0, 0, -1, -1, true, null, null);
        guard.harvest = sheep() || chest() ? null : farm;   // (cane, trees, cobble)
        guard.canes = (x, y, z) -> mc.level != null && mc.level.getBlockState(new BlockPos(x, y, z)).is(Blocks.SUGAR_CANE);
        BaseGuard.set(guard);
        OwnWalk.handsOff = true;
    }

    /** Gives the player back: no walk, no guard. */
    private void letGo() {
        try { OwnWalk.cancel(); } catch (RuntimeException | LinkageError e) { McbcMod.LOG.warn("[mcbc] farm: stopping the walk", e); }
        OwnWalk.handsOff = false;
        BaseGuard.clear();
        closeBox(Minecraft.getInstance());
        if (chopping != null && Minecraft.getInstance().gameMode != null) Minecraft.getInstance().gameMode.stopDestroyBlock();
        chopping = null;
        goal = null;
    }

    public static void pause(Minecraft mc, String why) {
        FarmRun r = current;
        if (r == null || r.paused) return;
        r.letGo();
        r.paused = true;
        r.say("farm " + r.farm.name() + ": paused (" + why + "). /mcbc resume or K carries on; /mcbc stop ends it.");
    }

    public static void resume(Minecraft mc) {
        FarmRun r = current;
        if (r == null || !r.paused) return;
        r.paused = false;
        r.ownerKeys.remember(mc);
        r.guardUp(mc);
        r.quiet = 0;
        r.say("farm " + r.farm.name() + ": resumed");
    }

    public static void stop(Minecraft mc, String why) {
        FarmRun r = current;
        if (r != null) r.end(mc, "farm " + r.farm.name() + ": harvest stopped: " + why + " (harvested " + r.gained(mc) + " " + r.what() + ")");
    }

    /** Every client tick (Driver.preTick). */
    public static void tick(Minecraft mc) {
        FarmRun r = current;
        if (r == null) return;
        try {
            r.step(mc);
        } catch (RuntimeException e) {
            McbcMod.LOG.error("[mcbc] farm", e);
            stop(mc, "internal error: " + e);
        }
    }

    private void end(Minecraft mc, String text) {
        letGo();
        current = null;
        say(text);
    }

    private void say(String m) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) mc.player.sendSystemMessage(Component.literal("[MCB] " + m));
        McbcMod.event(m);
    }

    private int gained(Minecraft mc) { return mc.player == null ? 0 : Math.max(0, carried(mc.player) - before); }

    private int carried(LocalPlayer p) {
        int n = 0;
        for (int i = 0; i < p.getInventory().getContainerSize(); i++) { ItemStack s = p.getInventory().getItem(i); if (output(s) && (!trees() || s.is(net.minecraft.tags.ItemTags.LOGS))) n += s.getCount(); }
        return n;
    }

    /** How many more of the farm's yield the inventory's 36 slots take. */
    private int room(LocalPlayer p) {
        int n = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack s = p.getInventory().getItem(i);
            if (s.isEmpty()) n += 64;
            else if (output(s)) n += Math.max(0, s.getMaxStackSize() - s.getCount());
        }
        return n;
    }

    private void step(Minecraft mc) {
        LocalPlayer p = mc.player;
        if (p == null || mc.level == null || mc.level != world) { stop(mc, "left the world"); return; }
        if (paused) return;
        if (p.isDeadOrDying()) { stop(mc, "the player died"); return; }
        String owner = ownerKeys.pressed(mc);
        if (owner != null) { pause(mc, owner); return; }
        t++;
        if (t % 4 == 0 && (p.isInLava() || p.isOnFire() || !cobble() && GatherRun.hazardNear(mc) != null)) { stop(mc, "lava or fire next to the bot"); return; }
        // an end of its own: three minutes with nothing more got, felled, planted or broken (a trunk or a drop that can't be had)
        int got = gained(mc) + felled + planted + mined;
        if (got != lastGot) { lastGot = got; gotAt = t; }
        else if (t - gotAt > NO_PROGRESS) { stop(mc, "nothing more got for three minutes"); return; }
        OwnWalk.tick(mc);
        if (cool > 0) cool--;
        if (!chest() && room(p) == 0) { stop(mc, "the inventory is full"); return; }

        // the whole box has to be loaded: an unloaded column reads as air
        BlockPos far = unloaded(mc);
        if (far != null) {
            quiet = 0;
            if (!walk(FAR, far, 1)) stop(mc, "could not get near enough to load the farm");
            return;
        }

        if (chest()) { emptyBoxes(mc); return; }
        if (trees()) { fell(mc); return; }
        if (cobble()) { mine(mc); return; }

        List<Cell> targets = sheep() ? new ArrayList<>() : CaneHarvest.breaks(farm, guard.canes);
        targets.removeIf(skipped::contains);
        List<Sheep> flock = sheep() ? woolly(mc) : new ArrayList<>();

        // a sheep in reach is shorn
        Sheep next = null;
        for (Sheep s : flock) if (next == null || s.distanceToSqr(p) < next.distanceToSqr(p)) next = s;
        if (next != null && p.isWithinEntityInteractionRange(next, -0.5) && p.hasLineOfSight(next)) {
            quiet = 0;
            if (goal != null) { OwnWalk.cancel(); goal = null; }
            if (cool == 0) shear(mc, next);
            return;
        }

        // 1. a cane in reach is broken
        Vec3 eye = p.getEyePosition();
        List<Cell> near = new ArrayList<>();
        for (Cell c : targets) if (AimFree.hitOn(mc, at(c), eye) != null) near.add(c);
        if (!near.isEmpty()) {
            quiet = 0;
            if (goal != null) { OwnWalk.cancel(); goal = null; }
            if (cool == 0) breakCane(mc, CaneHarvest.nearest(near, eye.x, eye.y, eye.z));
            return;
        }

        List<ItemEntity> loose = cane(mc);
        loose.removeIf(e -> left.contains(e.getId()));
        // (one still falling would put the goal in mid-air: wait for it to land)
        List<ItemEntity> drops = new ArrayList<>(loose);
        drops.removeIf(e -> !e.onGround() && !e.isInWater());
        ItemEntity drop = null;
        double bd = Double.MAX_VALUE;
        for (ItemEntity e : drops) { double d = e.distanceToSqr(p); if (d < bd) { bd = d; drop = e; } }
        // 2. drops close by, before it moves on; 3. the next cane; 4. the drops further off
        if (goal instanceof ItemEntity g && loose.contains(g)) { drop = g; bd = 0; }   // (it stays with one, bobbing or sliding)
        if (drop != null && (bd < 6 * 6 || targets.isEmpty() && next == null)) {
            quiet = 0;
            if (!walk(drop, drop.blockPosition(), -1)) { left.add(drop.getId()); giveUp(mc); }
            return;
        }
        if (!targets.isEmpty()) {
            quiet = 0;
            Cell c = CaneHarvest.nearest(targets, p.getX(), p.getY(), p.getZ());
            if (goal instanceof Cell g && targets.contains(g)) c = g;
            if (!walk(c, at(c), 2)) { skipped.add(c); giveUp(mc); }
            return;
        }
        if (next != null) {
            quiet = 0;
            if (goal instanceof Sheep g && flock.contains(g)) next = g;
            if (!walk(next, next.blockPosition(), 1)) { left.add(next.getId()); giveUp(mc); }
            return;
        }
        if (goal != null) { OwnWalk.cancel(); goal = null; }
        if (++quiet < SETTLE || !loose.isEmpty() && quiet < SETTLE_LOOSE) return;
        int lying = cane(mc).size();
        String text = "farm " + farm.name() + ": harvested " + gained(mc) + " " + what() + (sheep() ? " from " + shorn.size() + " sheep" : "");
        if (!skipped.isEmpty() || lying > 0) say("farm " + farm.name() + ": left " + (sheep() ? "" : skipped.size() + " canes it could not get to and ") + lying + " drops lying");
        end(mc, text);
    }

    /**
     * Keeps the walker going to {@code cell}: a new walk when what it goes to is another, or the last one ended short.
     * False when it is to be given up.
     */
    private boolean walk(Object what, BlockPos cell, int range) {
        boolean same = goal == what || what instanceof Cell && what.equals(goal);
        double d = Math.sqrt(cell.distSqr(Minecraft.getInstance().player.blockPosition()));
        if (!same) {
            goal = what;
            goalT = 0;
            walks = 1;
            goalBest = d;
            start(cell, range);
            return true;
        }
        if (d < goalBest - 4) {
            goalBest = d; goalT = 0; walks = 1;
            if (what == FAR) gotAt = t;   // (nearer a farm that is far off: not the standstill the three minutes are for)
        }
        if (++goalT > GOAL_LIMIT) return false;
        if (OwnWalk.walking()) {
            idleT = 0;
            // (a drop that slid or floated to another cell; another column to load)
            if (!cell.equals(goalAt) && goalT % 20 == 0) start(cell, range);
            return true;
        }
        // it stopped walking and does not have it: arrived short, or no way (a drop's pick-up delay passes meanwhile)
        if (++idleT < 20) return true;
        if (++walks > 3) return false;
        // (now beside a drop's cell; to a cane's very column. An item is taken only half a block below the feet: from
        // above, as on the edge of the row, "beside" is already true and it has to step down into the cell itself)
        boolean above = Minecraft.getInstance().player.getY() > cell.getY() + 0.5;
        start(cell, range < 0 && !above ? 1 : -1);
        return true;
    }

    private void giveUp(Minecraft mc) {
        OwnWalk.cancel();
        goal = null;
        if (++fails >= 3) stop(mc, "can't get to the farm or its drops without breaking or placing blocks");
    }

    private void start(BlockPos cell, int range) {
        goalAt = cell;
        idleT = 0;
        if (goal == FAR) OwnWalk.walkXZ(cell.getX(), cell.getZ());
        else if (range < 0) OwnWalk.walkTo(cell);
        else OwnWalk.walkNear(cell, range);
    }

    private void breakCane(Minecraft mc, Cell c) {
        BlockPos q = at(c);
        BlockHitResult hit = AimFree.hitOn(mc, q, mc.player.getEyePosition());
        if (hit == null) return;
        if (broken.merge(c, 1, Integer::sum) > BREAKS) { skipped.add(c); return; }
        fails = 0;
        GatherRun.lookAt(mc.player, hit.getLocation());
        mc.gameMode.startDestroyBlock(q, hit.getDirection());
        mc.player.swing(InteractionHand.MAIN_HAND);
        cool = BREAK_GAP;
    }

    private static BlockPos at(Cell c) { return new BlockPos(c.x(), c.y(), c.z()); }

    /** The middle of a column of the box that is not loaded, the nearest; or null. */
    private BlockPos unloaded(Minecraft mc) {
        BlockPos best = null;
        double bd = Double.MAX_VALUE;
        for (int x = farm.x0(); x <= farm.x1() + 15; x += 16) for (int z = farm.z0(); z <= farm.z1() + 15; z += 16) {
            int cx = Math.min(x, farm.x1()), cz = Math.min(z, farm.z1());
            if (mcbc.LocalClient.loaded(mc.level, cx, cz)) continue;
            BlockPos q = new BlockPos(cx, farm.y0(), cz);
            double d = q.distSqr(mc.player.blockPosition());
            if (d < bd) { bd = d; best = q; }
        }
        return best;
    }

    /** Where the farm's drops may come to lie: its box and a little round it (they pop off sideways and fall). */
    private AABB around() {
        return new AABB(farm.x0() - 3, farm.y0() - 3, farm.z0() - 3, farm.x1() + 4, farm.y1() + 3, farm.z1() + 4);
    }

    /** The sugar cane lying (or falling) about the farm. */
    private List<ItemEntity> cane(Minecraft mc) {
        List<ItemEntity> out = new ArrayList<>(mc.level.getEntitiesOfClass(ItemEntity.class, around()));
        out.removeIf(e -> e.isRemoved() || !output(e.getItem()));
        return out;
    }
}
