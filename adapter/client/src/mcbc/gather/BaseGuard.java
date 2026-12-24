package mcbc.gather;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import mcb.gather.ChestGuard;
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
 * holds if it tries anyway.
 * Round containers the survey could not reach ({@link ChestGuard}) nothing built is broken and nothing is put down;
 * natural ground there may be broken (Baritone and the own walker take it only as a last resort: no way out else). The run reads {@link #refused()} to notice that Baritone went for the base's blocks.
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
    /** Round containers the survey could not reach. */
    ChestGuard chests = ChestGuard.NONE;
    /** Not a base but these cells (the shell round a portal in the Nether); null for a base. */
    private final java.util.Set<BlockPos> cells;

    /** Nothing broken in these cells, and nothing put into them. */
    BaseGuard(java.util.Set<BlockPos> cells) {
        this.cells = cells;
        x0 = z0 = 0; x1 = z1 = -1;
        everywhere = false;
        placeMin = placeMax = null;
    }

    BaseGuard(int x0, int z0, int x1, int z1, boolean everywhere, BlockPos placeMin, BlockPos placeMax) {
        this.x0 = x0; this.z0 = z0; this.x1 = x1; this.z1 = z1;
        this.everywhere = everywhere;
        this.placeMin = placeMin; this.placeMax = placeMax;
        cells = null;
    }

    /** The box of a half-built build while the run fetches what it ran out of: nothing broken in it and nothing put into it,
     *  with or without a base guard up (a walker walled in does not pillar or bridge there: the fetch fails instead). */
    private static volatile java.util.function.Predicate<BlockPos> standing;

    static void standing(java.util.function.Predicate<BlockPos> keep) { standing = keep; }

    private static boolean built(BlockPos p) { var s = standing; return s != null && s.test(p); }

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
        if (cells != null) return cells.contains(new BlockPos(x, y, z));
        return inBase(x, z) && mcb.gather.BaseArea.blockInHeights(y, yLo, yHi);
    }

    /** In a zone round an unreached container now (Baritone's path search asks, on its own thread). */
    public static boolean chestCovers(int x, int y, int z) {
        BaseGuard g = active;
        return g != null && g.chests.covers(x, y, z);
    }

    /** Whether no block is put down there for an unreached container's sake: in a zone and not beside the build box. */
    public static boolean chestForbidsPlace(int x, int y, int z) {
        BaseGuard g = active;
        return g != null && g.chests.covers(x, y, z) && !(g.placeMin != null && x >= g.placeMin.getX() && x <= g.placeMax.getX()
            && y >= g.placeMin.getY() - g.climbDepth && y <= g.placeMax.getY() && z >= g.placeMin.getZ() && z <= g.placeMax.getZ());
    }

    /** Whether breaking the block there is refused for an unreached container's sake: the container itself, or
     *  something built in its zone. */
    public static boolean chestForbids(int x, int y, int z, BlockState s) {
        BaseGuard g = active;
        return g != null && (g.chests.holds(x, y, z) || g.chests.covers(x, y, z) && !mcbc.GatherBridge.natural(s));
    }

    private static boolean chestForbids(BlockPos p) {
        Minecraft mc = Minecraft.getInstance();
        return mc.level != null && chestForbids(p.getX(), p.getY(), p.getZ(), mc.level.getBlockState(p));
    }

    /** In the base's heights and sides, or in an unreached container's zone: no block is put down there but beside the box. */
    private boolean guarded(BlockPos p) {
        return inBase(p.getX(), p.getY(), p.getZ()) || chests.covers(p.getX(), p.getY(), p.getZ());
    }

    /** (own walker) Would a block put down at p be allowed by the guard? */
    boolean placeOk(BlockPos p) {
        // as allowsUse decides for a block put down at p (the open-sky rule inside the base included)
        Minecraft mc = Minecraft.getInstance();
        return !built(p) && placeAllowed(p) && (everywhere || !guarded(p) || (mc.level != null && mc.level.canSeeSky(p)));
    }

    /** (own walker) Whether a block may be put down at p now, guard or none. */
    static boolean mayPlace(BlockPos p) {
        BaseGuard g = active;
        return !built(p) && (g == null || g.placeOk(p));
    }

    private boolean placeAllowed(BlockPos p) {
        if (everywhere) return false;
        if (!guarded(p)) return true;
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
        return built(p) || g != null && (g.everywhere || g.guarded(p) || g.chests.holds(p.getX(), p.getY(), p.getZ()));
    }

    /** Whether {@link #allowsBreak} would refuse a break at p, without counting it (natural ground beside an unreached container may be broken). */
    static boolean refusesBreak(BlockPos p) {
        BaseGuard g = active;
        return built(p) || g != null && (g.everywhere || g.inBase(p.getX(), p.getY(), p.getZ()) || chestForbids(p));
    }

    /** Whether the guard up now keeps this very cell (the shell in the Nether; never a base): Baritone's planner asks, from its own thread. */
    public static boolean keepsCell(int x, int y, int z) {
        BaseGuard g = active;
        return g != null && g.cells != null && g.cells.contains(new BlockPos(x, y, z));
    }

    /** Whether the client may break the block at {@code p} now. */
    public static boolean allowsBreak(BlockPos p) {
        if (built(p)) return refuse(p);
        BaseGuard g = active;
        if (g == null) return true;
        if (g.everywhere || g.inBase(p.getX(), p.getY(), p.getZ()) || chestForbids(p)) return refuse(p);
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
        if (g == null && standing == null) return true;
        if (!(player.getItemInHand(hand).getItem() instanceof BlockItem)) return true;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return true;
        BlockPos pos = hit.getBlockPos();
        BlockState s = mc.level.getBlockState(pos);
        if (!player.isSecondaryUseActive() && (hand == InteractionHand.MAIN_HAND && usedByHand(s) || s.getMenuProvider(mc.level, pos) != null)) return true;   // it opens
        BlockPos target = s.canBeReplaced() ? pos : pos.relative(hit.getDirection());
        if (built(target)) return refuse(target);
        if (g == null) return true;
        if (g.placeAllowed(target) && (g.everywhere || !g.guarded(target) || mc.level.canSeeSky(target))) {
            if (g.inBase(target.getX(), target.getY(), target.getZ())) PLACED.add(target.immutable());
            return true;
        }
        return refuse(target);
    }
}
