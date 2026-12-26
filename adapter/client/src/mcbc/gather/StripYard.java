package mcbc.gather;

import mcb.gather.Stripping;
import mcbc.GatherBridge;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/**
 * Where a log is put down to be stripped, and the one rule about it: the block is never left standing. The block put
 * down is remembered until it is gone; {@link StripAction} takes it back as part of its step, and when that step is not
 * running (paused, stopped, running from lava) {@link #tick} breaks it from where the player is, as soon as it is in
 * reach and the player is not using attack or use. A run that goes on walks back to it first.
 * On by default : {@code -Dmcbc.strip=off} (MCBC_STRIP=off) turns stripping off; then the planner is
 * given no strip recipes and nothing here is ever called on to act.
 */
final class StripYard {
    private StripYard() { }

    static final boolean ON = "on".equals(OwnModes.mode("mcbc.strip", "MCBC_STRIP", "on"));
    /** Blocks kept between the spot and the build box. */
    static final int BOX_GAP = 2;
    /** Blocks kept between the spot and the base's footprint. */
    static final int BASE_GAP = 4;

    /** The block that is down now; null: none. */
    static BlockPos placed;
    private static Block plain, stripped;
    private static Object world;

    static void placing(Minecraft mc, BlockPos pos, Block plainBlock, Block strippedBlock) {
        placed = pos.immutable(); plain = plainBlock; stripped = strippedBlock; world = mc.level;
    }

    /** Whether the block put down is still there; forgets it when it is not. */
    static boolean standing(Minecraft mc) {
        if (placed == null) return false;
        if (mc.level == null || mc.level != world) { placed = null; return false; }
        if (!mc.level.hasChunkAt(placed)) return true;   // (walked far off: still there as far as is known)
        BlockState s = mc.level.getBlockState(placed);
        if (s.is(plain) || s.is(stripped)) return true;
        placed = null;
        return false;
    }

    static boolean leftover(BlockPos p) { return p != null && p.equals(placed); }

    /** One tick of breaking the block; the caller has it in reach. */
    static void breakIt(Minecraft mc) {
        LocalPlayer p = mc.player;
        if (mc.gui.screen() == null) GatherRun.hold(mc, st -> st.is(ItemTags.AXES));
        if (AimFree.ON && mc.gui.screen() == null) AimFree.digTarget = placed;   // (the vanilla client's own break, on this block)
        else mc.gameMode.continueDestroyBlock(placed, Direction.UP);
        p.swing(InteractionHand.MAIN_HAND);
    }

    static boolean inReach(LocalPlayer p, BlockPos pos) { return GatherRun.inReach(p, pos); }

    /** Every client tick: takes the block back when no strip step is doing it. */
    static void tick(Minecraft mc) {
        if (placed == null || mc.player == null || mc.gameMode == null) return;
        GatherRun r = GatherRun.current;
        if (r != null && r.stripping()) return;
        BlockPos was = placed;
        if (!standing(mc)) { mcbc.McbcMod.event("gather: took back the block put down for stripping at " + was.toShortString() + " (the step was not running)"); return; }
        if (mc.options.keyAttack.isDown() || mc.options.keyUse.isDown()) return;
        if (inReach(mc.player, placed)) breakIt(mc);
        else if (r == null && world != null) {
            mc.player.sendSystemMessage(net.minecraft.network.chat.Component.literal("[MCB] a block put down for stripping is still at " + placed.toShortString()));
            world = null;   // (said once; then forgotten)
        }
    }

    /** A cell for the block: in reach, on natural ground, nothing of a player's against it, not by the build or the base. */
    static BlockPos spot(Minecraft mc, GatherRun run) {
        LocalPlayer p = mc.player;
        BlockPos feet = p.blockPosition(), best = null;
        double bd = Double.MAX_VALUE;
        for (int dy = -1; dy <= 1; dy++) for (int dx = -3; dx <= 3; dx++) for (int dz = -3; dz <= 3; dz++) {
            BlockPos c = feet.offset(dx, dy, dz);
            if (run.badSpots.contains(c) || !safe(mc, run, c)) continue;
            if (p.getBoundingBox().inflate(0.3).intersects(new net.minecraft.world.phys.AABB(c))) continue;
            double d = p.getEyePosition().distanceTo(Vec3.atCenterOf(c.below()).add(0, 0.5, 0));
            if (d > 3.8) continue;
            if (d < bd) { bd = d; best = c; }
        }
        return best;
    }

    private static boolean safe(Minecraft mc, GatherRun run, BlockPos c) {
        if (GatherBridge.inBox(run.schem, run.origin, c, BOX_GAP)) return false;
        if (run.storage != null && run.storage.inBase(c.getX(), c.getZ(), BASE_GAP)) return false;
        if (BaseGuard.wouldRefuse(c)) return false;
        BlockState here = mc.level.getBlockState(c);
        if (!(here.isAir() || GatherRun.replaceable(here))) return false;
        BlockPos under = c.below();
        BlockState ground = mc.level.getBlockState(under);
        if (!GatherRun.standOn(mc, under) || ground.hasBlockEntity() || !GatherBridge.natural(ground)) return false;
        for (Direction d : Direction.values()) {
            BlockPos q = c.relative(d);
            BlockState s = mc.level.getBlockState(q);
            if (!s.getFluidState().isEmpty()) return false;
            if (d != Direction.DOWN && !(s.isAir() || GatherRun.replaceable(s) || GatherBridge.natural(s))) return false;
        }
        return true;
    }

    /** The recipes the planner is given: none when stripping is off. */
    static java.util.List<mcb.gather.Recipe> recipes() { return ON ? Stripping.recipes() : java.util.List.of(); }
}
