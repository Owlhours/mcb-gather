package mcbc.gather;

import java.util.HashSet;
import java.util.Set;
import mcb.gather.Concrete;
import mcb.gather.Step;
import mcbc.GatherBridge;
import mcbc.McbcMod;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/**
 * A {@link Step.Harden}: at one water cell ({@link Concrete#spot}) the powder goes in, turns to concrete, is mined back and
 * picked up, one block at a time. The bot stands on dry ground beside it, sneaking at the edge, and never goes into the
 * water. The cell has a solid floor, so the powder cannot fall away.
 *
 * <p>The one block that can be standing is remembered ({@link #placed}): stopped or paused, it is still mined back
 * ({@link #cleanupTick}); interrupted in a run that goes on (lava near), the next round mines it first.
 */
final class ConcreteAction extends GatherRun.Action {
    /** How far water is looked for: sideways and up or down, in loaded chunks. */
    static final int RADIUS = 64, HEIGHT = 16;
    /** Cells kept between the water (and the bot's feet) and the build box or the base. */
    static final int CLEAR = 4;
    static final String NO_WATER = "no water to set concrete in within " + RADIUS + " blocks";

    /** The block the run put down and has not mined back; null: none. */
    static BlockPos placed;
    private static Object placedIn;
    private static Block placedPowder, placedConcrete;
    /** {@link #cleanupTick}: breaking it now; and given up on (the player was told where it is). */
    private static boolean cleaning, abandoned;
    private static int cleanT;

    private final GatherRun run;
    /** Null: only mine back what was left. */
    private final Step.Harden h;
    private Concrete.Spot spot;
    private String sub = "find";
    private int subT, walkFails, target = -1, had;
    private double walkBest;
    private int walkGain;
    private final Set<BlockPos> bad = new HashSet<>();
    private BlockPos dropAt;
    boolean noWater;

    ConcreteAction(GatherRun run, Step.Harden h) { this.run = run; this.h = h; }

    private Item item() { return GameFacts.item(h.recipe().output()); }
    private Item powder() { return GameFacts.item(h.recipe().slots().get(0).get(0)); }

    // ------------------------------------------------------------------------------------------------- the block put down

    private static boolean ours(BlockState s) { return s.getBlock() == placedConcrete || s.getBlock() == placedPowder; }

    /** A block of this run is still standing somewhere in this world. */
    static boolean leftBehind(Minecraft mc) {
        if (placed == null) return false;
        if (mc.level != placedIn || !ours(mc.level.getBlockState(placed))) { placed = null; return false; }
        return true;
    }

    static boolean cleaning() { return cleaning; }

    /** Every client tick: while no run is at work (stopped, paused), the block put down is mined back. */
    static void cleanupTick(Minecraft mc) {
        GatherRun r = GatherRun.current;
        if (placed == null || abandoned || r != null && r.state != GatherRun.State.PAUSED && r.state != GatherRun.State.DONE) {
            if (cleaning) endCleanup(mc);
            return;
        }
        LocalPlayer p = mc.player;
        if (p == null || mc.level == null || mc.level != placedIn || p.isDeadOrDying()) { abandon(mc); return; }
        if (!ours(mc.level.getBlockState(placed))) { placed = null; endCleanup(mc); return; }
        if (!cleaning) { cleaning = true; cleanT = 0; }
        if (++cleanT > 20 * 12 || !GatherRun.inReach(p, placed)) { abandon(mc); return; }
        dig(mc, placed);
    }

    private static void endCleanup(Minecraft mc) {
        cleaning = false;
        AimFree.digTarget = null;
        if (mc.options != null) mc.options.keyAttack.setDown(false);
        if (mc.gameMode != null) mc.gameMode.stopDestroyBlock();
    }

    private static void abandon(Minecraft mc) {
        abandoned = true;
        if (cleaning) endCleanup(mc);
        String m = "a concrete block the run put down is still at " + placed.toShortString() + " (in the water)";
        McbcMod.event(m);
        if (mc.player != null) mc.player.sendSystemMessage(Component.literal("[MCB] " + m));
    }

    private static void dig(Minecraft mc, BlockPos at) {
        GatherRun.hold(mc, s -> Concrete.PICKAXES.contains(GameFacts.id(s.getItem())));
        GatherRun.lookAt(mc.player, Vec3.atCenterOf(at));
        AimFree.digTarget = at;
        mc.options.keyAttack.setDown(true);
        // (with a screen open, or aim-free off, the client's own key handling does not break it)
        if (!AimFree.ON || mc.gui.screen() != null) mc.gameMode.continueDestroyBlock(at, Direction.UP);
    }

    // ----------------------------------------------------------------------------------------------------------- the step

    private void go(String next) { sub = next; subT = 0; }

    @Override String tick(Minecraft mc) {
        LocalPlayer p = mc.player;
        if (h != null && target < 0) target = GatherRun.count(p, item()) + h.times();
        subT++;
        switch (sub) {
            case "find" -> {
                releaseKeys(mc);
                boolean recover = leftBehind(mc);
                if (!recover) {
                    if (h == null || GatherRun.count(p, item()) >= target) return GatherRun.OK;
                    if (!ready(mc)) return roomLeft(p) ? GatherRun.OK : "no room in the inventory for " + h.recipe().output();
                    spot = find(mc);
                    if (spot == null) { noWater = bad.isEmpty(); return noWater ? NO_WATER : "no other water to set concrete in"; }
                    run.note("  water at " + spot.x() + " " + spot.y() + " " + spot.z());
                } else spot = null;
                walkBest = Double.MAX_VALUE;
                walkGain = 0;
                go("walk");
            }
            case "walk" -> {
                boolean recover = spot == null;
                BlockPos to = recover ? placed : new BlockPos(spot.standX(), spot.standY(), spot.standZ());
                if (to == null) { go("find"); return null; }
                boolean there = recover ? GatherRun.inReach(p, placed) : p.blockPosition().equals(to);
                if (there && p.onGround() && !p.isInWater()) {
                    GatherWalk.cancel();
                    if (GatherWalk.pathing()) return null;
                    go(recover ? "break" : "edge");
                    had = 0;
                    return null;
                }
                double d = Math.sqrt(p.blockPosition().distSqr(to));
                if (d < walkBest - 1) { walkBest = d; walkGain = subT; }
                if (subT == 1 || subT % 40 == 0 && !GatherWalk.walking()) {
                    GatherWalk.walkNear(to, recover ? 2 : 0);   // (the cell itself: "get to" is done beside it)
                }
                if (subT - walkGain > 20 * 30) {
                    GatherWalk.cancel();
                    if (recover) return giveUpLeft(mc);
                    bad.add(new BlockPos(spot.x(), spot.y(), spot.z()));
                    if (++walkFails >= 3) return "could not walk to water to set concrete in";
                    go("find");
                }
            }
            case "edge" -> {
                // to the edge of the block, over the water: sneaking does not let it fall in. (A toggled crouch key cannot be held: stay put)
                BlockPos w = new BlockPos(spot.x(), spot.y(), spot.z());
                if (mc.options.toggleCrouch() != null && mc.options.toggleCrouch().get()) { go("place"); return null; }
                GatherRun.lookAt(p, new Vec3(w.getX() + 0.5, p.getEyeY(), w.getZ() + 0.5));
                mc.options.keyShift.setDown(true);
                mc.options.keyUp.setDown(subT > 3 && subT <= 15);
                if (subT > 18) go("place");
            }
            case "place" -> {
                if (p.isInWater()) { releaseKeys(mc); walkBest = Double.MAX_VALUE; walkGain = 0; go("walk"); return null; }
                BlockPos w = new BlockPos(spot.x(), spot.y(), spot.z());
                BlockState s = mc.level.getBlockState(w);
                if (leftBehind(mc)) { had = GatherRun.count(p, item()); go("break"); return null; }
                if (!ready(mc)) { releaseKeys(mc); return roomLeft(p) ? GatherRun.OK : "no room in the inventory for " + h.recipe().output(); }
                if (subT > 60) {   // the water did not come back, or the powder would not go in
                    bad.add(w);
                    if (++walkFails >= 3) return "the powder would not go into the water";
                    go("find");
                    return null;
                }
                if (s.getBlock() != Blocks.WATER || subT % 10 != 2) return null;
                if (!GatherRun.hold(mc, st -> st.is(powder()))) return null;
                placed = w;
                placedIn = mc.level;
                placedPowder = Block.byItem(powder());
                placedConcrete = Block.byItem(item());
                abandoned = false;
                had = GatherRun.count(p, item());
                GatherRun.useOn(mc, w.below(), Direction.UP);
            }
            case "break" -> {
                if (placed == null || !ours(mc.level.getBlockState(placed))) {
                    dropAt = placed;
                    placed = null;
                    AimFree.digTarget = null;
                    mc.options.keyAttack.setDown(false);
                    go(h == null || spot == null ? "find" : "pickup");
                    return null;
                }
                if (!GatherRun.inReach(p, placed)) { releaseKeys(mc); spot = null; walkBest = Double.MAX_VALUE; walkGain = 0; go("walk"); return null; }
                if (subT > 20 * 12) return giveUpLeft(mc);
                dig(mc, placed);
            }
            case "pickup" -> {
                int now = GatherRun.count(p, item());
                if (now > had) {
                    run.phase = "setting concrete: " + (h.times() - Math.max(0, target - now)) + "/" + h.times() + " " + h.recipe().output();
                    if (now >= target) { releaseKeys(mc); return GatherRun.OK; }
                    go("place");
                } else if (subT > 60) {
                    releaseKeys(mc);
                    ItemEntity e = lying(mc);
                    if (e == null) { go("find"); return null; }
                    run.note("  a " + h.recipe().output() + " drifted off to " + e.blockPosition().toShortString() + ": going after it");
                    dropAt = e.blockPosition();
                    go("fetch");
                }
            }
            case "fetch" -> {
                // from dry ground beside it only
                if (GatherRun.count(p, item()) > had || subT > 20 * 15) {
                    if (GatherRun.count(p, item()) <= had) run.note("  a " + h.recipe().output() + " was left at " + dropAt.toShortString());
                    GatherWalk.cancel();
                    go("find");
                } else if (subT == 1) {
                    for (BlockPos q : new BlockPos[] {dropAt.above(), dropAt.north(), dropAt.south(), dropAt.east(), dropAt.west(),
                            dropAt.north().above(), dropAt.south().above(), dropAt.east().above(), dropAt.west().above(), dropAt})
                        if (GatherRun.standable(mc.level, q) && mc.level.getFluidState(q).isEmpty()) { GatherWalk.getTo(q); break; }
                }
            }
            default -> { return "internal error: " + sub; }
        }
        return null;
    }

    private boolean roomLeft(LocalPlayer p) { return Chests.freeSlots(p) > 0 || GatherRun.topUp(p, item()) > 0; }

    /** Powder, a pickaxe (checked before each block: it cannot break half way) and room for the drop. */
    private boolean ready(Minecraft mc) {
        LocalPlayer p = mc.player;
        return GatherRun.count(p, powder()) > 0 && GatherRun.carriesAny(p, Concrete.PICKAXES) && roomLeft(p);
    }

    private String giveUpLeft(Minecraft mc) {
        String m = "could not mine back the concrete at " + placed.toShortString();
        abandon(mc);
        placed = null;   // (told: the run does not go for it again)
        return m;
    }

    private ItemEntity lying(Minecraft mc) {
        for (ItemEntity e : mc.level.getEntitiesOfClass(ItemEntity.class, mc.player.getBoundingBox().inflate(8, 4, 8)))
            if (e.getItem().getItem() == item()) return e;
        return null;
    }

    /** The nearest water cell that will do, or null. */
    Concrete.Spot find(Minecraft mc) {
        Concrete.World w = world(mc);
        BlockPos p = mc.player.blockPosition();
        BlockPos.MutableBlockPos q = new BlockPos.MutableBlockPos();
        Concrete.Spot best = null;
        long bd = Long.MAX_VALUE;
        for (int dx = -RADIUS; dx <= RADIUS; dx++) for (int dz = -RADIUS; dz <= RADIUS; dz++) for (int dy = -HEIGHT; dy <= HEIGHT; dy++) {
            long d = (long) dx * dx + (long) dz * dz + 4L * dy * dy;
            if (d >= bd) continue;
            q.set(p.getX() + dx, p.getY() + dy, p.getZ() + dz);
            if (mc.level.getBlockState(q).getBlock() != Blocks.WATER || bad.contains(q)) continue;
            Concrete.Spot s = Concrete.spot(w, q.getX(), q.getY(), q.getZ(), p.getX(), p.getZ());
            if (s != null) { best = s; bd = d; }
        }
        return best;
    }

    private Concrete.World world(Minecraft mc) {
        return new Concrete.World() {
            private final BlockPos.MutableBlockPos q = new BlockPos.MutableBlockPos();
            @Override public String block(int x, int y, int z) { return BuiltInRegistries.BLOCK.getKey(mc.level.getBlockState(q.set(x, y, z)).getBlock()).getPath(); }
            @Override public boolean source(int x, int y, int z) {
                BlockState s = mc.level.getBlockState(q.set(x, y, z));
                return s.getBlock() == Blocks.WATER && s.getFluidState().isSource();
            }
            @Override public boolean barred(int x, int y, int z) {
                return GatherBridge.inBox(run.schem, run.origin, new BlockPos(x, y, z), CLEAR)
                    || run.storage != null && run.storage.hasBase && run.storage.inBase(x, z, CLEAR);
            }
        };
    }

    private static void releaseKeys(Minecraft mc) {
        if (mc.options == null) return;
        mc.options.keyShift.setDown(false);
        mc.options.keyUp.setDown(false);
        mc.options.keyAttack.setDown(false);
        AimFree.digTarget = null;
    }

    @Override void stop(Minecraft mc) { GatherWalk.cancel(); letGo(mc); }

    @Override void letGo(Minecraft mc) {
        releaseKeys(mc);
        if ("break".equals(sub) && mc.gameMode != null) mc.gameMode.stopDestroyBlock();
    }

    // (walking may dig; it puts nothing down, so that nothing placed is left by the water)
    @Override boolean placeOk() { return false; }

    @Override public String toString() { return h == null ? "mining back a concrete block" : "setting concrete: 0/" + h.times() + " " + h.recipe().output(); }
}
