package mcbc.gather;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

/**
 * The last line that keeps a gathering run off the player's base: while it is up, every client block break inside
 * the base is refused, and so is every block placed there (except next to the build box under the open sky, where the
 * run puts its stations and its chest). While the run looks into the containers, nothing is broken or placed anywhere.
 *
 * <p>Baritone is first kept from trying (no breaking or placing while the player is in the base); this guard is what
 * holds if it tries anyway. The run reads {@link #refused()} to notice that Baritone went for the base's blocks.
 * Called from {@code AreaFenceMixin} on every break and use; no Baritone types here.</p>
 */
public final class BaseGuard {
    private static volatile BaseGuard active;
    private static final AtomicInteger REFUSED = new AtomicInteger();
    private static volatile BlockPos lastRefused;
    /** Cells inside a base where a block placement was let through (the run's temporary blocks and stations), in order. */
    private static final List<BlockPos> PLACED = new CopyOnWriteArrayList<>();

    static List<BlockPos> placed() { return PLACED; }

    /** The base, sideways (all heights): inclusive x0..x1, z0..z1. */
    final int x0, z0, x1, z1;
    /** The base's height range (its containers' heights, 24 below to 16 above); all heights when not set. */
    int yLo = Integer.MIN_VALUE, yHi = Integer.MAX_VALUE;
    /** Nothing broken or placed anywhere (looking into the containers). */
    final boolean everywhere;
    /** Where blocks may be placed even inside the base (the build box and a margin); null = nowhere. */
    final BlockPos placeMin, placeMax;
    /** How far below the margin blocks may also be placed: set only while the walk back is climbing (down to 12
     *  below the box floor, same footprint). */
    volatile int climbDepth;

    BaseGuard(int x0, int z0, int x1, int z1, boolean everywhere, BlockPos placeMin, BlockPos placeMax) {
        this.x0 = x0; this.z0 = z0; this.x1 = x1; this.z1 = z1;
        this.everywhere = everywhere;
        this.placeMin = placeMin; this.placeMax = placeMax;
    }

    static void set(BaseGuard g) { active = g; }

    static void clear() { active = null; }

    static BaseGuard active() { return active; }

    /** Breaks and placements refused since the game started. */
    public static int refused() { return REFUSED.get(); }

    public static BlockPos lastRefused() { return lastRefused; }

    boolean inBase(int x, int z) {
        return x >= x0 && x <= x1 && z >= z0 && z <= z1;
    }

    boolean inBase(int x, int y, int z) {
        return inBase(x, z) && mcb.gather.BaseArea.blockInHeights(y, yLo, yHi);
    }

    /** (own walker) Would a block put down at p be allowed by the guard? */
    boolean placeOk(BlockPos p) {
        // as allowsUse decides for a block put down at p (the open-sky rule inside the base included)
        Minecraft mc = Minecraft.getInstance();
        return placeAllowed(p) && (everywhere || !inBase(p.getX(), p.getY(), p.getZ()) || (mc.level != null && mc.level.canSeeSky(p)));
    }

    private boolean placeAllowed(BlockPos p) {
        if (everywhere) return false;
        if (!inBase(p.getX(), p.getY(), p.getZ())) return true;
        return placeMin != null && p.getX() >= placeMin.getX() && p.getX() <= placeMax.getX() && p.getY() >= placeMin.getY() - climbDepth
            && p.getY() <= placeMax.getY() && p.getZ() >= placeMin.getZ() && p.getZ() <= placeMax.getZ();
    }

    private static boolean refuse(BlockPos p) {
        REFUSED.incrementAndGet();
        lastRefused = p.immutable();
        return false;
    }

    /** Whether the guard would refuse a break at p (without counting it): the own miner leaves those alone. */
    public static boolean wouldRefuse(BlockPos p) {
        BaseGuard g = active;
        return g != null && (g.everywhere || g.inBase(p.getX(), p.getY(), p.getZ()));
    }

    /** Whether the client may break the block at {@code p} now. */
    public static boolean allowsBreak(BlockPos p) {
        BaseGuard g = active;
        if (g == null) return true;
        if (g.everywhere || g.inBase(p.getX(), p.getY(), p.getZ())) return refuse(p);
        return true;
    }

    /** Doors, gates, buttons and the like: a click with a block in the main hand works them and puts nothing down (one in the off
     *  hand would be put down: the off hand's click does not work them). */
    private static boolean usedByHand(BlockState s) {
        var b = s.getBlock();
        if (b instanceof net.minecraft.world.level.block.DoorBlock d) return d.type().canOpenByHand();
        if (b instanceof net.minecraft.world.level.block.TrapDoorBlock) return b != net.minecraft.world.level.block.Blocks.IRON_TRAPDOOR;
        return b instanceof net.minecraft.world.level.block.FenceGateBlock || b instanceof net.minecraft.world.level.block.ButtonBlock
            || b instanceof net.minecraft.world.level.block.LeverBlock || b instanceof net.minecraft.world.level.block.BedBlock
            || b instanceof net.minecraft.world.level.block.EnderChestBlock;
    }

    /**
     * Whether a use on a block may go ahead: refused only when it would put a block down where the guard forbids it
     * (a block item in hand, and the block clicked is not one that opens).
     */
    public static boolean allowsUse(Player player, InteractionHand hand, BlockHitResult hit) {
        BaseGuard g = active;
        if (g == null) return true;
        if (!(player.getItemInHand(hand).getItem() instanceof BlockItem)) return true;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return true;
        BlockPos pos = hit.getBlockPos();
        BlockState s = mc.level.getBlockState(pos);
        if (!player.isSecondaryUseActive() && (hand == InteractionHand.MAIN_HAND && usedByHand(s) || s.getMenuProvider(mc.level, pos) != null)) return true;   // it opens
        BlockPos target = s.canBeReplaced() ? pos : pos.relative(hit.getDirection());
        if (g.placeAllowed(target) && (g.everywhere || !g.inBase(target.getX(), target.getY(), target.getZ()) || mc.level.canSeeSky(target))) {
            if (g.inBase(target.getX(), target.getY(), target.getZ())) PLACED.add(target.immutable());
            return true;
        }
        return refuse(target);
    }
}
